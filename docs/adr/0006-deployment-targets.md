# 6. Kubernetes as the reference deployment, Cloud Run for the public demo

Status: accepted

## Context

The service should run the way it would run in a company (Kubernetes, CI/CD) and also be reachable publicly for reviewers at no or near-zero cost.

## Decision

- **Kubernetes** manifests (Kustomize) are the reference: 2+ replicas, probes, resource limits, HPA, PodDisruptionBudget, NetworkPolicy, restricted security context. A `kind` overlay runs it locally with an in-cluster PostgreSQL. The Jenkins pipeline deploys here and rolls back automatically on a failed rollout.
- **Google Cloud Run** hosts the public demo: it scales to zero, has a free tier, and runs the same container image. The database is a managed PostgreSQL (see docs/deployment.md for cost options).
- On Cloud Run the background poller is disabled (`INBOX_POLLER_ENABLED=false`) because the CPU is paused between requests. Retries run when Cloud Scheduler calls `POST /api/v1/inbox/drain`.

## Consequences

- One image, two targets: what is tested locally is what runs in production.
- The demo depends on a third-party free-tier database. If that tier changes, the database moves; the service only needs a new `DB_URL`.
