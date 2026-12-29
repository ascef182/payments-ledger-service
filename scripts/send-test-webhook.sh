#!/usr/bin/env bash
# Sends a correctly signed fake Stripe event to a running service, the way Stripe would.
# Usage: scripts/send-test-webhook.sh <type> [payment_intent_id] [amount_in_cents] [amount_refunded]
#   types: payment_intent.succeeded | payment_intent.payment_failed | charge.refunded
# Env:   BASE_URL (default http://localhost:8080), STRIPE_WEBHOOK_SECRET (default whsec_local_dev_only),
#        PRODUCT (default bladiq), CURRENCY (default usd), EVENT_ID (default random)
set -euo pipefail

type="${1:?event type required}"
pi="${2:-pi_$(date +%s)}"
amount="${3:-4900}"
refunded="${4:-$amount}"
base_url="${BASE_URL:-http://localhost:8080}"
secret="${STRIPE_WEBHOOK_SECRET:-whsec_local_dev_only}"
product="${PRODUCT:-bladiq}"
currency="${CURRENCY:-usd}"
event_id="${EVENT_ID:-evt_$(head -c 8 /dev/urandom | od -An -tx1 | tr -d ' \n')}"
now="$(date +%s)"

case "$type" in
  payment_intent.succeeded)
    object="{\"id\":\"$pi\",\"object\":\"payment_intent\",\"amount\":$amount,\"amount_received\":$amount,\"currency\":\"$currency\",\"created\":$now,\"latest_charge\":\"ch_${pi#pi_}\",\"metadata\":{\"product\":\"$product\"},\"status\":\"succeeded\"}" ;;
  payment_intent.payment_failed)
    object="{\"id\":\"$pi\",\"object\":\"payment_intent\",\"amount\":$amount,\"currency\":\"$currency\",\"created\":$now,\"metadata\":{\"product\":\"$product\"},\"status\":\"requires_payment_method\"}" ;;
  charge.refunded)
    object="{\"id\":\"ch_${pi#pi_}\",\"object\":\"charge\",\"amount\":$amount,\"amount_refunded\":$refunded,\"currency\":\"$currency\",\"payment_intent\":\"$pi\"}" ;;
  *)
    echo "unsupported type: $type" >&2; exit 1 ;;
esac

payload="{\"id\":\"$event_id\",\"object\":\"event\",\"type\":\"$type\",\"created\":$now,\"livemode\":false,\"data\":{\"object\":$object}}"
signature="$(printf '%s' "$now.$payload" | openssl dgst -sha256 -hmac "$secret" -hex | sed 's/^.*= //')"

echo ">> $type $pi (event $event_id)"
curl -sS -X POST "$base_url/webhooks/stripe" \
  -H "Content-Type: application/json" \
  -H "Stripe-Signature: t=$now,v1=$signature" \
  --data-raw "$payload"
echo
