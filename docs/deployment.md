# Deployment

The same container image runs everywhere. Configuration comes only from environment variables (see the table in the README).

## Local: Docker Compose

```bash
docker compose up --build
./scripts/smoke-test.sh
```

## Local Kubernetes: kind

```bash
./scripts/kind-up.sh                       # creates the cluster, builds and loads the image, applies k8s/overlays/kind
kubectl -n payments get pods
kubectl -n payments port-forward svc/payments-ledger-service 8080:80
./scripts/smoke-test.sh
```

`k8s/base` is environment-neutral. An overlay per environment sets the namespace, image and secrets. The kind overlay also runs PostgreSQL as a StatefulSet; real environments use a managed database.

Rolling updates use `maxUnavailable: 0`, so capacity never drops during a deploy. A `preStop` pause and Spring Boot's graceful shutdown let in-flight requests finish. Because webhook processing is idempotent and claimed with `SKIP LOCKED`, old and new pods can safely run side by side during a rollout.

Database migrations run at startup (Flyway). They are written to be backwards compatible with the previous release (add columns and tables; drop only in a later release), so a rollback of the application does not need a rollback of the schema.

## Google Cloud Run (public demo)

Cloud Run runs the container on demand and scales to zero.

### One-time setup

Replace `PROJECT` and `REGION`.

```bash
gcloud config set project PROJECT
gcloud services enable run.googleapis.com artifactregistry.googleapis.com secretmanager.googleapis.com \
  iamcredentials.googleapis.com cloudscheduler.googleapis.com

# Container registry
gcloud artifacts repositories create payments --repository-format=docker --location=REGION

# Runtime identity: can only read its own secrets
gcloud iam service-accounts create payments-runtime
for s in payments-db-url payments-db-user payments-db-password payments-stripe-webhook-secrets payments-api-keys; do
  gcloud secrets create "$s" --replication-policy=automatic
  gcloud secrets add-iam-policy-binding "$s" \
    --member="serviceAccount:payments-runtime@PROJECT.iam.gserviceaccount.com" \
    --role=roles/secretmanager.secretAccessor
done
# Add values with: printf '%s' 'VALUE' | gcloud secrets versions add NAME --data-file=-
```

Database: any PostgreSQL 14+ works. Options:

| Option | Cost | Notes |
|---|---|---|
| A free-tier managed PostgreSQL (for example Supabase or Neon) | free within the tier's limits | Good for a demo. Free projects may pause when idle. Use `sslmode=require` in `DB_URL`. |
| Cloud SQL for PostgreSQL | paid, no free tier | Same network as Cloud Run, backups and high availability. Check the current price before creating. |

GitHub deploys with **Workload Identity Federation**, so no service account key is ever created:

```bash
gcloud iam service-accounts create github-deployer
# roles: run.admin, artifactregistry.writer, iam.serviceAccountUser on payments-runtime
# then create a workload identity pool + OIDC provider for token.actions.githubusercontent.com,
# restricted to this repository, and allow it to impersonate github-deployer.
```

Then set these repository **variables** (not secrets, none of them is sensitive): `GCP_PROJECT_ID`, `GCP_REGION`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DEPLOY_SERVICE_ACCOUNT`, `GCP_RUNTIME_SERVICE_ACCOUNT`.

### Deploy

Run the **Deploy to Cloud Run** workflow from the Actions tab. It tests, builds, pushes, deploys and checks readiness.

### Retries on Cloud Run

Cloud Run pauses the CPU between requests, so the background poller is disabled there (`INBOX_POLLER_ENABLED=false`). Events are still processed inline on arrival. For retries, a Cloud Scheduler job calls the drain endpoint every few minutes with an API key that has `payments:write`:

```bash
gcloud scheduler jobs create http payments-inbox-drain --location=REGION --schedule="*/5 * * * *" \
  --http-method=POST --uri="https://SERVICE_URL/api/v1/inbox/drain" \
  --headers="X-API-Key=SCHEDULER_KEY"
```

### Pointing Stripe at it

In the Stripe Dashboard (test mode), add an endpoint `https://SERVICE_URL/webhooks/stripe` for `payment_intent.succeeded`, `payment_intent.payment_failed` and `charge.refunded`, then store its signing secret in `payments-stripe-webhook-secrets`.
