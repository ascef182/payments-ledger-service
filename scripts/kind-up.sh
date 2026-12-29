#!/usr/bin/env bash
# Creates a local Kubernetes cluster with kind and deploys the service and PostgreSQL to it.
# Needs: docker, kind, kubectl.  Then: kubectl -n payments port-forward svc/payments-ledger-service 8080:80
set -euo pipefail
cd "$(dirname "$0")/.."
overlay=k8s/overlays/kind

kind get clusters | grep -qx payments || kind create cluster --config "$overlay/kind-cluster.yaml"
[ -f "$overlay/secrets.env" ] || cp "$overlay/secrets.env.example" "$overlay/secrets.env"
[ -f "$overlay/postgres.env" ] || cp "$overlay/postgres.env.example" "$overlay/postgres.env"
# keep the app's DB password in sync with postgres.env
pw="$(grep '^POSTGRES_PASSWORD=' "$overlay/postgres.env" | cut -d= -f2-)"
sed -i.bak "s|^DB_PASSWORD=.*|DB_PASSWORD=$pw|" "$overlay/secrets.env" && rm -f "$overlay/secrets.env.bak"

docker build -t payments-ledger-service:local .
kind load docker-image payments-ledger-service:local --name payments

kubectl apply -k "$overlay"
kubectl -n payments rollout status statefulset/postgres --timeout=180s
kubectl -n payments rollout status deployment/payments-ledger-service --timeout=300s
kubectl -n payments get pods
