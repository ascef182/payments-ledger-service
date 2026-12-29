# Manual test results: local Mac, 2026-12-29

Environment: macOS 26.7 on Apple Silicon (arm64), Docker Desktop 29.6 with 8 GB and 8 CPUs, JDK 21.0.13, kind v0.33.0 (kindnet, Kubernetes node image from kind), Stripe CLI 1.57.0 on the test-mode sandbox of the CazaTech account. Commits referenced are on `main` and not pushed.

## Automated and build checks

| Check | Result | Notes |
|---|---|---|
| `./mvnw verify` | pass | 68 tests (37 unit, 31 integration), 95.6% line and 81.3% branch coverage |
| `docker compose up --build` + `scripts/smoke-test.sh` | pass | Compose secret override was broken before commit `c78d5cb` |
| `docker build ci/jenkins` | pass | Docker CLI and buildx were missing before `a8f01a4` |
| Jenkins job, build without deploy | pass | After `68e126f` (Testcontainers host override) |
| Jenkins job, `DEPLOY=true` on `main` | pass | Image `localhost:5001/payments-ledger-service:68e126fed4db` rolled out |
| Jenkins rollback drill (bad image, local unpushed commit) | pass | Rollout timed out, pipeline logged `Rollout failed, rolling back`, undo restored the previous image |

## Stripe test mode (manual plan section 2)

| # | Result | Notes |
|---|---|---|
| 2.1 | pass | `payment_intent.succeeded` with `metadata[product]=bladiq`: payment `SUCCEEDED`, product `bladiq` |
| 2.2 | pass | `stripe events resend`: `200`, journal entries unchanged (4). The CLI does not print the body |
| 2.3 | pass | Partial refund of US$ 8,00 in the Dashboard (test mode, Chrome): payment `PARTIALLY_REFUNDED`, `refundedAmount` 800 |
| 2.4 | pass | Remaining US$ 12,00 in the Dashboard: payment `REFUNDED`, `refundedAmount` 2000. Bladiq revenue 7000 and refunds 3500 match the sum of the known payments |
| 2.5 | pass | `payment_intent.payment_failed`: payment `FAILED`, no journal entry |
| 2.6 | pass | `customer.created`: `IGNORED`. Needs `customer.created` in `stripe listen --events` |
| 2.7 | pass | Succeeded payment without product metadata: booked to `revenue:unassigned` |

Trial balance after section 2: `debits = credits = 10500`, balanced.

## Kubernetes, kind (manual plan section 7)

| # | Result | Notes |
|---|---|---|
| 7.1 | pass | Postgres and 2 app pods `Running`/`Ready`. Each app pod restarted once on first start (database not ready yet) |
| 7.2 | pass | Smoke test `OK` through a port-forward |
| 7.3 | pass | Pod deleted while a load generator inside the cluster read the API: 161 responses, all `200`. The load was read-only (GET) |
| 7.4 | pass | Nonexistent image: rollout stuck in `ImagePullBackOff`, old pods kept serving (all `200`). `rollout undo` restored the image |

Also checked on the cluster: read-only root filesystem (`/app` not writable, `/tmp` writable), UID 10001, namespace label `restricted`, and NetworkPolicy enforced (a control pod outside the policy reached port 443, the app pod did not).

## Swagger (plan step 3)

| Check | Result | Notes |
|---|---|---|
| Authorize with the read key, `GET /api/v1/payments` | pass | `200`, the JSON of the payment |
| `POST /api/v1/inbox/drain` with the admin key | pass | `200`, `{"processed": 0}`: nothing was due |
| `POST /api/v1/reconciliations` with `docs/samples/stripe-balance-report.csv` | pass | `201`, 4 rows, all `MISSING_IN_LEDGER`: the sample uses `pi_demo_*` IDs that the database does not have, so `MATCHED` was not exercised |

## Not run in this phase

- Manual plan sections 1, 3, 4, 5 and 6: they belong to later phases.
- Cloud Run and everything after phase 1.
- A reconciliation file with the service's own payment IDs, to see `MATCHED`.

## 6.1 Reconciliation with a real Stripe report

Method: the Reporting API `balance_change_from_activity.itemized.3` is not reachable from the Stripe CLI (it only exposes Sigma `query-runs`) nor from the connected Stripe tools (they route report requests to analytics). The CSV was built from `stripe balance_transactions list` in test mode, with the source expanded. The file lives outside the repo, in the scratchpad. Columns: `balance_transaction_id, created_utc, currency, gross, fee, net, reporting_category, payment_intent_id`. Ten rows.

Result, upload to `POST /api/v1/reconciliations` with the period of today: `MATCHED` 2, `AMOUNT_MISMATCH` 2, `MISSING_AT_PROVIDER` 2, `MISSING_IN_LEDGER` 0.

| Payment | Ledger | Result | Why |
|---|---|---|---|
| `pi_3Us5652U9133PASO02WAIh9e` (BRL 59,90, refunded) | BRL | MATCHED | Charge and refund amounts agree |
| `pi_3Us54Z2U9133PASO0b9vATx5` (BRL 59,90, refunded) | BRL | MATCHED | Charge and refund amounts agree |
| `pi_3Us3vH2U9133PASO121IKTeU` (US$ 20,00) | USD | AMOUNT_MISMATCH | The report is in the settlement currency, BRL. Charged 11358 BRL, refunded 11357 BRL, against 2000 USD in the ledger |
| `pi_3Us3vS2U9133PASO0e5oT1wZ` (US$ 20,00) | USD | AMOUNT_MISMATCH | Same cause: the report is in BRL |
| `pi_3Us56BJy2CmJJKVs0EEca4xH` (BRL, refunded in the ledger) | BRL | MISSING_AT_PROVIDER | Its application fee `fee_1Us56BJy2CmJJKVsvcBx4M7F` exists in this account, but the charge `ch_3Us56BJy2CmJJKVs0M05syId` does not (`resource_missing`). Hypothesis: the payment belongs to a connected account, whose balance is not in this report. Not confirmed |
| `pi_smoke_*` (US$ 20,00) | USD | MISSING_AT_PROVIDER | Expected: the smoke test writes straight to the database |

What this shows:

- The three BRL payments that were not made in this session are in the ledger, and two of them are `MATCHED`. The listener forwarded them to the service. So the expectation that other projects' payments would be `MISSING_IN_LEDGER` was wrong for these cases.
- **Real gap found:** the parser reads `currency` and `gross` from the report, which are in the settlement currency. The ledger stores the presentment currency (the currency the customer paid). For any payment whose presentment currency differs from the account's settlement currency, the match fails by design. The fix needs a decision on which report columns to use: the presentment amount columns of the report, or the charge's own amount. It was not changed here. See the question at the end of the phase report.

## Open question

Three BRL payments (`pi_3Us5652U9133PASO02WAIh9e`, `pi_3Us54Z2U9133PASO0b9vATx5`, `pi_3Us56BJy2CmJJKVs0EEca4xH`), created around 15:24 and 15:26 local time, were not made by this session. They are fully refunded in the test account. The owner has not yet said who created them.
