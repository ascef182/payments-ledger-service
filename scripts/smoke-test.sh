#!/usr/bin/env bash
# End-to-end check of a running service: pay, refund, duplicate delivery, read back, reconcile.
# Env: BASE_URL, STRIPE_WEBHOOK_SECRET, READ_KEY (default local-read-key), ADMIN_KEY (default local-admin-key)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
base_url="${BASE_URL:-http://localhost:8080}"
read_key="${READ_KEY:-local-read-key}"
admin_key="${ADMIN_KEY:-local-admin-key}"
pi="pi_smoke_$(date +%s)"

fail() { echo "FAIL: $*" >&2; exit 1; }

curl -fsS "$base_url/actuator/health/readiness" | grep -q '"UP"' || fail "service not ready"

EVENT_ID="evt_${pi}_pay" "$here/send-test-webhook.sh" payment_intent.succeeded "$pi" 5000
dup="$(EVENT_ID="evt_${pi}_pay" "$here/send-test-webhook.sh" payment_intent.succeeded "$pi" 5000)"
echo "$dup" | grep -q '"duplicate":true' || fail "duplicate delivery was not detected"
"$here/send-test-webhook.sh" charge.refunded "$pi" 5000 1500

payment="$(curl -fsS -H "X-API-Key: $read_key" "$base_url/api/v1/payments?limit=200" | tr ',' '\n' | grep -A8 "\"$pi\"" || true)"
echo "$payment" | grep -q '"refundedAmount":1500' || fail "refund not applied"
echo "$payment" | grep -q 'PARTIALLY_REFUNDED' || fail "wrong payment status"

curl -fsS -H "X-API-Key: $read_key" "$base_url/api/v1/ledger/trial-balance" | grep -q '"balanced":false' && fail "books are not balanced"

code="$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "X-API-Key: $read_key" "$base_url/api/v1/inbox/drain")"
[ "$code" = "403" ] || fail "read key could write (HTTP $code)"

csv="$(mktemp)"
printf 'balance_transaction_id,created_utc,currency,gross,fee,net,reporting_category,payment_intent_id\n' > "$csv"
printf 'txn_a,%s,usd,50.00,1.75,48.25,charge,%s\n' "$(date -u '+%Y-%m-%d %H:%M:%S')" "$pi" >> "$csv"
printf 'txn_b,%s,usd,-15.00,0.00,-15.00,refund,%s\n' "$(date -u '+%Y-%m-%d %H:%M:%S')" "$pi" >> "$csv"
report="$(curl -fsS -X POST -H "X-API-Key: $admin_key" -F "file=@$csv;type=text/csv" \
  "$base_url/api/v1/reconciliations?from=$(date -u -d '-1 min' +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || date -u +%Y-%m-%dT00:00:00Z)")"
rm -f "$csv"
echo "$report" | grep -q "\"providerPaymentId\":\"$pi\",\"currency\":\"USD\",\"status\":\"MATCHED\"" || fail "reconciliation did not match: $report"

echo "OK: smoke test passed against $base_url"
