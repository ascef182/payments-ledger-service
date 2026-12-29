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
| 2.3 | pending | Partial refund in the Dashboard: to be done by the owner |
| 2.4 | pending | Full refund in the Dashboard: to be done by the owner |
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

## Not run in this phase

- Swagger walk-through (plan step 3, with the owner).
- Manual plan sections 1, 3, 4, 5 and 6: they belong to later phases or need the owner.
- Cloud Run and everything after phase 1.
