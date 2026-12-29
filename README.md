# Payments Ledger Service

A Java 21 / Spring Boot 4 microservice that receives payment webhooks from Stripe, applies each one **exactly once**, books every money movement in a **double-entry ledger** and **reconciles** the books against Stripe's balance report.

It is the payments backbone for three small SaaS products I run (`bladiq`, `dragenda` and a CRM). Each of them used to handle Stripe webhooks on its own, with the usual problems: duplicate deliveries, refunds arriving before the payment they belong to, and no simple way to prove that what we recorded matches what Stripe actually moved.

---

## Contents

- [What it does](#what-it-does)
- [Architecture](#architecture)
- [How a webhook becomes a ledger entry](#how-a-webhook-becomes-a-ledger-entry)
- [The ledger](#the-ledger)
- [Reconciliation](#reconciliation)
- [AI explanations](#ai-explanations)
- [API](#api)
- [Running it](#running-it)
- [Testing](#testing)
- [CI/CD](#cicd)
- [Security](#security)
- [Observability](#observability)
- [Architecture decisions](#architecture-decisions)
- [Limitations and next steps](#limitations-and-next-steps)

## What it does

| Problem | How the service handles it |
|---|---|
| Stripe retries a webhook, or sends it twice | Every event is stored with a unique `(provider, event_id)` key. A second delivery is acknowledged and ignored. |
| The same payment shows up in two different events | Ledger entries have an idempotency key built from the **business fact** (`stripe:payment_intent:pi_123:succeeded`), not from the delivery. |
| A refund arrives before its payment | The event is kept and retried with exponential backoff until the payment exists. |
| An event can never be applied (bad data) | It goes to `DEAD` after a permanent error or too many retries, visible through the API, and can be requeued after a fix. |
| Two replicas process at the same time | Workers claim events with `SELECT ... FOR UPDATE SKIP LOCKED`, so each event is handled by exactly one worker. |
| A bug writes unbalanced books | PostgreSQL itself rejects any journal entry whose debits and credits differ, and refuses `UPDATE`/`DELETE` on ledger rows. |
| "Do our numbers match Stripe?" | Upload Stripe's itemized balance report and get a per-payment report: matched, amount mismatch, missing in the ledger, missing at Stripe. |

## Architecture

```mermaid
flowchart LR
    stripe["Stripe"] -- "signed webhook" --> api

    subgraph service["payments-ledger-service (Spring Boot)"]
        api["Webhook endpoint<br/>verify signature"] --> inbox[("inbox_events")]
        inbox --> processor["Inbox processor<br/>inline + background poller"]
        processor --> handler["Stripe event handler"]
        handler --> payments[("payments")]
        handler --> ledger["Ledger service"]
        ledger --> entries[("journal_entries<br/>ledger_lines")]
        recon["Reconciliation"] --> payments
        rest["REST API<br/>API keys + scopes"] --> payments
        rest --> entries
        rest --> recon
    end

    ops["Operator / product backends"] -- "X-API-Key" --> rest
    report["Stripe balance report (CSV)"] --> recon
```

- **One PostgreSQL database**, accessed with plain SQL through Spring's `JdbcClient` (see [ADR 3](docs/adr/0003-jdbc-over-jpa.md)).
- **Flyway** owns the schema. The ledger rules live in the database too, not only in Java.
- **Stateless** application: any number of replicas can run side by side.

Code layout (`src/main/java/com/cazatech/payments`):

| Package | Responsibility |
|---|---|
| `webhook` | Stripe signature verification and the webhook endpoint |
| `inbox` | Storing events, claiming and processing them, retries, operator endpoints |
| `payment` | Payment records and the Stripe event handler |
| `ledger` | Chart of accounts, journal entries, balances |
| `reconciliation` | CSV parsing, matching, stored reports |
| `security` | API key authentication and authorization rules |

## How a webhook becomes a ledger entry

```mermaid
sequenceDiagram
    autonumber
    participant S as Stripe
    participant W as Webhook endpoint
    participant DB as PostgreSQL
    participant P as Inbox processor

    S->>W: POST /webhooks/stripe (Stripe-Signature)
    W->>W: HMAC-SHA256 over raw body, constant-time compare, 5 min window
    W->>DB: INSERT inbox_events ... ON CONFLICT DO NOTHING
    Note over W,DB: committed: the event can no longer be lost
    W->>P: try to process now (inline)
    P->>DB: BEGIN; SELECT ... FOR UPDATE SKIP LOCKED
    P->>DB: SAVEPOINT; upsert payment; insert journal entry + lines
    P->>DB: UPDATE inbox_events SET status = 'PROCESSED'; COMMIT
    W-->>S: 200 {"received": true, "duplicate": false}
    Note over P,DB: on failure: ROLLBACK TO SAVEPOINT,<br/>status FAILED + next_attempt_at, retried by the poller
```

The answer to Stripe depends only on step 3. Whatever happens during processing, the event is already stored, so Stripe never needs to retry because of our own bugs.

### Inbox event lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING: stored
    PENDING --> PROCESSED: applied
    PENDING --> IGNORED: not relevant / already applied
    PENDING --> FAILED: retryable error
    FAILED --> PROCESSED: retry succeeds
    FAILED --> FAILED: retry fails (backoff doubles)
    FAILED --> DEAD: max attempts reached
    PENDING --> DEAD: permanent error
    DEAD --> PENDING: operator retry
```

### Events handled

| Stripe event | Effect |
|---|---|
| `payment_intent.succeeded` | Creates the payment and posts *debit Stripe balance / credit revenue* |
| `payment_intent.payment_failed` | Records the failed attempt. No money moves. A later success on the same intent wins. |
| `charge.refunded` | `amount_refunded` is cumulative, so only the difference from what is already booked is posted. Stale or repeated refund events change nothing. |
| anything else | Stored and marked `IGNORED` |

The product comes from `metadata.product` on the PaymentIntent. Unknown values are booked to `unassigned`, so money is never dropped, only flagged.

## The ledger

Every money movement is a **journal entry** with two or more **lines**. Each line debits or credits one account, in integer minor units (cents). For every currency in an entry, debits must equal credits.

```mermaid
erDiagram
    payments ||--o{ journal_entries : "has"
    inbox_events ||--o{ journal_entries : "caused"
    journal_entries ||--|{ ledger_lines : "contains"
    accounts ||--o{ ledger_lines : "posted to"

    payments {
        uuid id PK
        text provider_payment_id "pi_..."
        text product
        char currency
        bigint amount
        bigint refunded_amount
        text status
    }
    journal_entries {
        uuid id PK
        text idempotency_key UK
        uuid payment_id FK
        bigint source_event_id FK
        timestamptz occurred_at
    }
    ledger_lines {
        bigint id PK
        uuid entry_id FK
        text account_code
        char currency
        text direction "DEBIT or CREDIT"
        bigint amount "always > 0"
    }
    accounts {
        text code PK
        char currency PK
        text type
    }
    inbox_events {
        bigint id PK
        text provider
        text event_id
        text status
        int attempts
        jsonb payload
    }
```

Example: a US$ 100.00 payment for `bladiq`, then a US$ 30.00 refund.

| Entry | Account | Debit | Credit |
|---|---|---:|---:|
| Payment `pi_1` | `assets:stripe:balance` | 10000 | |
| | `revenue:bladiq` | | 10000 |
| Refund on `pi_1` | `contra-revenue:refunds:bladiq` | 3000 | |
| | `assets:stripe:balance` | | 3000 |

Stripe balance: 7000 (debit-normal). Revenue: 10000, refunds: 3000, so net revenue is 7000. `GET /api/v1/ledger/trial-balance` shows total debits = total credits per currency.

Two database guards back the Java validation:

1. A **deferred constraint trigger** checks each entry at commit time (at least two lines, balanced per currency). The application also forces the check right after posting with `SET CONSTRAINTS ALL IMMEDIATE`, so an error surfaces inside the processing savepoint.
2. **Append-only triggers** reject `UPDATE` and `DELETE` on `journal_entries` and `ledger_lines`. Corrections are new, reversing entries.

## Reconciliation

Stripe's *Balance change from activity (itemized)* report lists every balance transaction. Upload it and the service compares, per PaymentIntent, what Stripe charged and refunded with what the ledger recorded.

```bash
curl -X POST http://localhost:8080/api/v1/reconciliations \
  -H "X-API-Key: local-admin-key" \
  -F "file=@docs/samples/stripe-balance-report.csv"
```

| Status | Meaning | Typical cause |
|---|---|---|
| `MATCHED` | Same charged and refunded amounts, in the currency the customer paid | |
| `AMOUNT_MISMATCH` | Both sides know the payment but disagree | Partial capture, a refund event that failed |
| `MISSING_IN_LEDGER` | Stripe moved money we never booked | Webhook endpoint was down, event is `DEAD` |
| `MISSING_AT_PROVIDER` | We booked a payment the report does not show for the period | Test data, wrong period, a bug |

Columns are found by name: `balance_transaction_id`, `reporting_category`, `currency`, `gross` and `payment_intent_id` are required. `fee`, `created_utc`, `customer_facing_amount` and `customer_facing_currency` are optional.

Items are compared in the **currency the customer paid**, which is the currency the ledger stores. Reports in another settlement currency (for example a USD payment settled in BRL) match when the customer-facing columns are present. Without them, a payment paid in another currency is rejected with a message that names the missing column.

The report's `totals` (gross, fees and net per currency) are in the **settlement currency**, and the response says so in `totalsBasis`. Decimal amounts are converted to minor units with the currency's own number of decimals, rejecting extra precision instead of rounding. Runs are stored and can be read back later.

The sample file in `docs/samples` uses made-up `pi_demo_*` IDs, so it only shows `MISSING_IN_LEDGER`. To see `MATCHED`, export the *Balance change from activity (itemized)* report from the Stripe Dashboard in test mode, after making payments through the service.

Payments made on **Stripe Connect connected accounts** are out of scope: they are not reconciled and the event handler does not separate them from the platform's money. See [ADR 7](docs/adr/0007-reconcile-in-customer-currency.md).

## AI explanations

An operator looking at a reconciliation item that is not `MATCHED` can ask why, and what to check next. The service collects the facts for that item and asks Claude (`claude-opus-5-6`, through Spring AI) for a short explanation. The model never decides anything and never changes data.

```bash
curl -X POST http://localhost:8080/api/v1/reconciliations/$RUN_ID/items/$ITEM_ID/explanation \
  -H "X-API-Key: <key with reconciliation:explain>"
```

```mermaid
flowchart TD
    A[Operator asks for an explanation] --> B{Scope reconciliation:explain?}
    B -- no --> X1[403 Forbidden]
    B -- yes --> C{app.ai.enabled?}
    C -- no --> X2[503 Service Unavailable]
    C -- yes --> D[Collect facts: item, amounts, deltas, period, inbox events]
    D --> E{Cached answer for these facts?}
    E -- yes --> R[Return cached explanation with the facts]
    E -- no --> F{Daily limit reached?}
    F -- yes --> X3[429 Too Many Requests]
    F -- no --> G[Call claude-opus-5-6]
    G --> H{One valid JSON object?}
    H -- no, refusal, cut off, or invalid --> X4[502 Bad Gateway, call recorded]
    H -- yes --> S[Store answer, return it with the facts]
```

The response always includes the **facts** the explanation was based on, so it can be checked: status, payment intent, ledger and provider amounts, deltas, settlement amounts, report period and inbox events. Only ids, amounts, currencies, statuses and timestamps are sent, plus the first 200 characters of an inbox event's last error. No names, emails or card data.

The explanation has a fixed shape: `summary`, `likelyCause` (one of a fixed list, `UNKNOWN` when the facts do not support a cause), `suggestedActions` and `confidence` (`LOW`, `MEDIUM`, `HIGH`). Output that does not match that shape is rejected with `502`, never shown.

**Off by default.** Set `APP_AI_ENABLED=true` and `ANTHROPIC_API_KEY` in the environment to enable it. The key is read from the environment only and is never stored in the repository. Each explanation is cached per item, model and facts, so asking again for unchanged facts costs nothing. `app.ai.daily-limit` (default 50) caps the paid calls per day (UTC).

Cost per call is measured in the manual test plan (section 8) and recorded in [the results file](docs/testing/results-2026-12-29-local.md). Prices come from Anthropic's pricing page for Opus 5.6: US$ 4 per million input tokens and US$ 20 per million output tokens. See [ADR 8](docs/adr/0008-ai-explains-never-decides.md).

## API

Interactive documentation: `/swagger-ui.html` (OpenAPI at `/v3/api-docs`).

| Method | Path | Scope | Purpose |
|---|---|---|---|
| `POST` | `/webhooks/stripe` | Stripe signature | Receive an event |
| `GET` | `/api/v1/payments?product=&status=&limit=&offset=` | `payments:read` | List payments |
| `GET` | `/api/v1/payments/{id}` | `payments:read` | Payment with its journal entries |
| `GET` | `/api/v1/ledger/accounts` | `payments:read` | Balances per account |
| `GET` | `/api/v1/ledger/trial-balance` | `payments:read` | Debits vs credits per currency |
| `GET` | `/api/v1/inbox/summary` | `payments:read` | Event counts per status |
| `GET` | `/api/v1/inbox/events?status=DEAD` | `payments:read` | Inspect failed events |
| `GET` | `/api/v1/inbox/events/{id}` | `payments:read` | One event with its raw payload |
| `POST` | `/api/v1/inbox/events/{id}/retry` | `payments:write` | Requeue a `DEAD`/`FAILED` event |
| `POST` | `/api/v1/inbox/drain?max=100` | `payments:write` | Process due events now |
| `POST` | `/api/v1/reconciliations` | `payments:write` | Upload a report (multipart `file`) |
| `GET` | `/api/v1/reconciliations[/{id}]` | `payments:read` | Stored runs |
| `POST` | `/api/v1/reconciliations/{runId}/items/{itemId}/explanation` | `reconciliation:explain` | AI explanation of a non-`MATCHED` item (costs money, off by default) |
| `GET` | `/actuator/health/{liveness,readiness}` | public | Probes |
| `GET` | `/actuator/prometheus` | `metrics:read` | Metrics |

Errors use [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details (`application/problem+json`).

## Running it

Requirements: JDK 21 and Docker.

```bash
# Everything in containers: PostgreSQL + the service on http://localhost:8080
docker compose up --build

# Send signed test events, the way Stripe would
./scripts/send-test-webhook.sh payment_intent.succeeded pi_demo_1 4900
./scripts/send-test-webhook.sh charge.refunded pi_demo_1 4900 1000

# Read them back (local keys are defined in docker-compose.yml)
curl -H "X-API-Key: local-read-key" localhost:8080/api/v1/payments
curl -H "X-API-Key: local-read-key" localhost:8080/api/v1/ledger/trial-balance

# End-to-end check of a running instance
./scripts/smoke-test.sh
```

With real Stripe test-mode events, using the [Stripe CLI](https://docs.stripe.com/stripe-cli):

```bash
# `--events` is required by the Stripe CLI (1.57+). Only the events the service handles are forwarded.
stripe listen --forward-to localhost:8080/webhooks/stripe \
  --events payment_intent.succeeded,payment_intent.payment_failed,charge.refunded   # prints a whsec_... secret
STRIPE_WEBHOOK_SECRETS=whsec_... docker compose up --build
stripe trigger payment_intent.succeeded --add "payment_intent:metadata[product]=bladiq"
```

Configuration (environment variables):

| Variable | Default | Notes |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | local PostgreSQL | JDBC URL |
| `STRIPE_WEBHOOK_SECRETS` | none, **required** | One or more `whsec_...`, comma separated, for rotation. `docker-compose.yml` falls back to a local development value. |
| `API_KEYS` | none | `name\|scope1,scope2\|sha256;...`. Create entries with `scripts/new-api-key.sh` |
| `INBOX_POLLER_ENABLED` | `true` | Disable on platforms that pause CPU between requests |
| `SPRING_PROFILES_ACTIVE` | `prod` in the image | `prod` switches logs to structured JSON (ECS) |

Kubernetes (local cluster with [kind](https://kind.sigs.k8s.io/)):

```bash
./scripts/kind-up.sh                                   # cluster + local registry on localhost:5001 + the app
kubectl -n payments port-forward svc/payments-ledger-service 8080:80
./scripts/smoke-test.sh
```

The local Jenkins in [`ci/jenkins`](ci/jenkins) pushes to that registry and deploys to this cluster, with automatic rollback. Run `docker compose down` or `kind delete cluster --name payments` when you are done.

Deployment details for Kubernetes and Google Cloud Run: [docs/deployment.md](docs/deployment.md).

## Testing

```bash
./mvnw verify   # unit + integration tests + 80% line coverage gate (needs Docker)
```

| Level | Tool | What it proves |
|---|---|---|
| Unit (`*Test`) | JUnit 5, AssertJ | Signature verification, money conversion, double-entry validation, CSV parsing, matching, backoff |
| Integration (`*IT`) | Spring Boot test, MockMvc, Testcontainers PostgreSQL 17 | Full HTTP → database flows on a real PostgreSQL |
| Smoke | `scripts/smoke-test.sh` | A running deployment works end to end |
| Manual | [docs/testing/manual-test-plan.md](docs/testing/manual-test-plan.md) | Exploratory and release checks, including real Stripe test events |

Integration tests include the cases that usually break payment systems:

- the same event delivered 10 times **concurrently** is applied once,
- 4 workers draining 60 events in parallel never process one twice,
- a refund that arrives before its payment is retried and then applied,
- an event that keeps failing ends `DEAD` and can be requeued,
- raw SQL that tries to write unbalanced books, or edit ledger rows, is rejected by PostgreSQL,
- every API key scope rule.

Current numbers: 76 tests, about 95% line coverage and 81% branch coverage (JaCoCo report in `target/site/jacoco`).

## CI/CD

| Pipeline | File | What it does |
|---|---|---|
| GitHub Actions | [`.github/workflows/ci.yml`](.github/workflows/ci.yml) | On every push and PR: `./mvnw verify`, kustomize + kubeconform validation of the manifests, image build |
| GitHub Actions | [`.github/workflows/deploy-cloud-run.yml`](.github/workflows/deploy-cloud-run.yml) | Manual: test, build, push to Artifact Registry, deploy to Cloud Run, smoke check. Authenticates with Workload Identity Federation (no keys stored). |
| Jenkins | [`Jenkinsfile`](Jenkinsfile) | Unit tests, integration tests and coverage, manifest rendering, image build; on `main` with `DEPLOY=true`: push and `kubectl` rollout with automatic `rollout undo` on failure |

[`ci/jenkins`](ci/jenkins) contains a Jenkins image configured as code (JCasC + Job DSL) that runs the `Jenkinsfile` locally.

## Security

- **Webhook authenticity**: HMAC-SHA256 over the exact raw body, constant-time comparison (`MessageDigest.isEqual`), and a 5-minute timestamp window against replays. Several secrets can be active at once for zero-downtime rotation. The service refuses to start without one.
- **API authentication**: API keys in the `X-API-Key` header. Only SHA-256 hashes are configured, so a leaked config or environment dump does not leak a working key. Every configured hash is compared in constant time.
- **Authorization**: least privilege with scopes (`payments:read`, `payments:write`, `metrics:read`). Anything not explicitly allowed is denied.
- **Stateless API**: no sessions or cookies, so CSRF does not apply and is disabled deliberately.
- **Error responses** never include stack traces or internal messages. A rejected signature returns only "Invalid webhook signature"; details go to the log.
- **Input limits**: 5 MB uploads, 100,000 report rows, validated query parameters, strict currency and amount parsing.
- **Data integrity in the database**: unique keys for idempotency, check constraints on amounts and statuses, balanced-entry and append-only triggers.
- **Container**: non-root user (UID 10001), works with a read-only root filesystem, all Linux capabilities dropped and privilege escalation blocked in Kubernetes, `restricted` Pod Security Standard on the namespace, NetworkPolicy allowing only port 8080 in, and only DNS and PostgreSQL out.
- **Secrets** never live in the repository: environment variables locally, Kubernetes Secrets generated from git-ignored files, Google Secret Manager on Cloud Run.
- **Supply chain**: Dependabot for Maven, Docker and GitHub Actions.

## Observability

- `GET /actuator/health/liveness` and `/readiness` (readiness includes the database), used by Kubernetes probes.
- Prometheus metrics at `/actuator/prometheus`, including:
  - `payments_webhook_received_total{provider,type,duplicate}`
  - `payments_inbox_processed_total{provider,outcome}`
  - `payments_inbox_events{status}`: alert when `DEAD > 0` or `PENDING` keeps growing
- Structured JSON logs (Elastic Common Schema) in the `prod` profile, one line per processed event.

## Architecture decisions

Short records of the main choices and their trade-offs, in [`docs/adr`](docs/adr):

1. [Store webhooks in an inbox before processing them](docs/adr/0001-inbox-before-processing.md)
2. [Double-entry ledger with rules enforced by PostgreSQL](docs/adr/0002-double-entry-ledger-in-postgres.md)
3. [Plain SQL with JdbcClient instead of JPA](docs/adr/0003-jdbc-over-jpa.md)
4. [Money as integer minor units](docs/adr/0004-money-as-minor-units.md)
5. [Hashed API keys with scopes](docs/adr/0005-hashed-api-keys-with-scopes.md)
6. [Kubernetes as the reference deployment, Cloud Run for the public demo](docs/adr/0006-deployment-targets.md)
7. [Reconcile in the customer's currency; Stripe Connect out of scope](docs/adr/0007-reconcile-in-customer-currency.md)
8. [The AI explains reconciliation items; it never decides and never writes](docs/adr/0008-ai-explains-never-decides.md)

## Limitations and next steps

- **Fees** are reported by reconciliation but not booked yet. Next: post `expense:stripe-fees` entries from `balance_transaction` data.
- **PIX** (Brazil's instant payments) as a second provider: the inbox and ledger are provider-agnostic, only a new `ProviderEventHandler` is needed.
- **Outbound notifications** to the products (for example "payment succeeded") through a transactional outbox, written in the same transaction as the ledger entry.
- **Disputes and payouts** (`charge.dispute.*`, `payout.*`) are stored but not booked.
- **Per-product API keys** restricted to their own data (today scopes are global).
- **Stripe Connect** is out of scope. Events with an `account` field are booked to the platform ledger without being identified, and their balances are not reconciled. See [ADR 7](docs/adr/0007-reconcile-in-customer-currency.md).

## License

[MIT](LICENSE)
