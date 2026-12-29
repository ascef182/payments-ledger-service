# Manual test plan

Automated tests cover the logic. This plan is for checks that need a person: a real Stripe account, a real deployment, and judgement about what the API returns. Run it before a release and after deploying to a new environment.

## Setup

| Item | Value |
|---|---|
| Service | `BASE_URL`, e.g. `http://localhost:8080` (`docker compose up --build`) |
| Keys | `READ_KEY` with `payments:read`, `ADMIN_KEY` with all scopes |
| Stripe | Test mode account, [Stripe CLI](https://docs.stripe.com/stripe-cli) logged in |
| Webhook secret | `stripe listen --forward-to $BASE_URL/webhooks/stripe` prints it; start the service with it |

Record for each case: date, environment, result (pass/fail), notes.

## 1. Health and documentation

| # | Steps | Expected |
|---|---|---|
| 1.1 | `GET /actuator/health/readiness` | `200`, `{"status":"UP"}` |
| 1.2 | Stop the database, repeat 1.1 | `503`, status `DOWN`. Start it again: back to `UP` without restarting the service |
| 1.3 | Open `/swagger-ui.html` | All endpoints listed, grouped by tag, with the API key scheme |

## 2. Webhooks with real Stripe events

| # | Steps | Expected |
|---|---|---|
| 2.1 | `stripe trigger payment_intent.succeeded --add "payment_intent:metadata[product]=bladiq"` | CLI shows `200` from the service. `GET /api/v1/payments` lists the payment as `SUCCEEDED`, product `bladiq` |
| 2.2 | In the Stripe Dashboard, open that event and click **Resend** | `200` with `"duplicate":true`. Still one journal entry for the payment |
| 2.3 | Refund part of the payment in the Dashboard | Payment becomes `PARTIALLY_REFUNDED`, `refundedAmount` matches, a second journal entry appears |
| 2.4 | Refund the rest | Payment `REFUNDED`. `GET /api/v1/ledger/accounts`: `assets:stripe:balance` back to its value before 2.1 |
| 2.5 | `stripe trigger payment_intent.payment_failed` | Payment `FAILED`, no journal entry |
| 2.6 | `stripe trigger customer.created` | `200`; event `IGNORED` in `GET /api/v1/inbox/events?status=IGNORED` |
| 2.7 | Trigger a payment without `metadata.product` | Booked to `revenue:unassigned` |

## 3. Webhook security

| # | Steps | Expected |
|---|---|---|
| 3.1 | `curl -X POST $BASE_URL/webhooks/stripe -H 'Content-Type: application/json' -d '{}'` (no signature) | `400`, body says only "Invalid webhook signature". Nothing stored |
| 3.2 | Send a valid signed event, then change one character of the body and send it with the same header | `400` |
| 3.3 | Replay a captured request (same body and header) 6 minutes later | `400` (outside the tolerance window) |
| 3.4 | Restart with `STRIPE_WEBHOOK_SECRETS=new,old`; send events signed with each | Both accepted (rotation) |
| 3.5 | Start the service with no webhook secret | The service refuses to start, with a clear message |

## 4. Failure and recovery

| # | Steps | Expected |
|---|---|---|
| 4.1 | `./scripts/send-test-webhook.sh charge.refunded pi_order_test 5000 1000` before any payment for `pi_order_test` | `200`. Event `FAILED` with "not recorded yet" in `lastError` |
| 4.2 | `./scripts/send-test-webhook.sh payment_intent.succeeded pi_order_test 5000`, wait for the next poll (or `POST /api/v1/inbox/drain` with `ADMIN_KEY`) | The refund from 4.1 becomes `PROCESSED`; payment `PARTIALLY_REFUNDED` |
| 4.3 | `CURRENCY=zzz ./scripts/send-test-webhook.sh payment_intent.succeeded` | Event `DEAD` immediately, no payment created |
| 4.4 | `POST /api/v1/inbox/events/{id}/retry` on a `PROCESSED` event | `404`, nothing changes |
| 4.5 | Kill the service (`docker compose kill app`) right after sending an event, then start it again | The event is either processed or picked up by the poller after restart. Never applied twice |

## 5. API access control

| # | Steps | Expected |
|---|---|---|
| 5.1 | `GET /api/v1/payments` without a key | `401`, `application/problem+json`, `WWW-Authenticate` header |
| 5.2 | Same with a wrong key | `401` |
| 5.3 | `POST /api/v1/inbox/drain` with `READ_KEY` | `403` |
| 5.4 | `GET /actuator/env` with `ADMIN_KEY` | `403` (not exposed to anyone) |
| 5.5 | `GET /actuator/prometheus` with `ADMIN_KEY` | `200`, contains `payments_inbox_events` |

## 6. Reconciliation

| # | Steps | Expected |
|---|---|---|
| 6.1 | After section 2, download the *Balance change from activity, itemized* report for today from the Stripe Dashboard and upload it to `POST /api/v1/reconciliations` | Payments from section 2 are `MATCHED`; totals match the Dashboard |
| 6.2 | Edit one `gross` value in the file and upload again | That payment is `AMOUNT_MISMATCH` with a readable `detail` |
| 6.3 | Add a row for a payment intent the service never saw | `MISSING_IN_LEDGER` |
| 6.4 | Upload `docs/samples/stripe-balance-report.csv` on an empty database | Every payment intent is `MISSING_IN_LEDGER`; payout rows are ignored |
| 6.5 | Upload a file without the `gross` column | `400` naming the missing column |

## 7. Kubernetes (kind)

| # | Steps | Expected |
|---|---|---|
| 7.1 | `./scripts/kind-up.sh` | Postgres and 2 app pods `Running` and `Ready` |
| 7.2 | Port-forward and run `./scripts/smoke-test.sh` | `OK` |
| 7.3 | `kubectl -n payments delete pod <one app pod>` while sending events in a loop | No failed requests; the replacement pod becomes ready |
| 7.4 | `kubectl -n payments set image deployment/payments-ledger-service app=payments-ledger-service:does-not-exist` | Rollout does not complete, old pods keep serving; `kubectl rollout undo` restores it |
