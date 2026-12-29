# 1. Store webhooks in an inbox before processing them

Status: accepted

## Context

Stripe delivers webhooks **at least once**. It retries on timeouts and non-2xx answers, sometimes delivers the same event twice, and does not guarantee order. If the endpoint processes the event inside the request and fails halfway, we either lose the event or apply part of it.

## Decision

The webhook endpoint does three things only: verify the signature, insert the raw event into `inbox_events` with `ON CONFLICT (provider, event_id) DO NOTHING`, and answer 200. Processing happens after the insert is committed:

- **inline**, right away in the same request, for low latency;
- by a **background poller** for retries and anything inline processing did not finish.

Each event is processed in one transaction that claims the row with `SELECT ... FOR UPDATE SKIP LOCKED`, runs the handler inside a savepoint, and updates the event status. Business changes and the "processed" mark commit together.

Failures are split in two:
- `RetryableProcessingException` (for example a refund before its payment): `FAILED`, retried with exponential backoff (5 s, 10 s, 20 s... capped at 30 min);
- `PermanentProcessingException` (for example an unknown currency): `DEAD` at once.

After `max-attempts`, a retryable event also becomes `DEAD`. Operators inspect and requeue `DEAD` events through the API.

## Consequences

- Stripe's view depends only on a single insert, so our bugs never cause Stripe retries or lost events.
- Duplicate deliveries cost one cheap insert.
- `SKIP LOCKED` lets several replicas work on the same table without coordination and without blocking each other.
- Delivery-level idempotency is not enough on its own: Stripe can describe the same fact in two different events. The ledger therefore has its own business-level idempotency key (ADR 2).
- On platforms that pause the CPU between requests (Cloud Run with request-based billing), the poller does not run reliably. There, retries are triggered by calling `POST /api/v1/inbox/drain` from a scheduler.

## Alternatives considered

- **Process inside the request**: simpler, but a failure halfway leaves partial state and makes Stripe retry.
- **A message broker (Kafka, Pub/Sub)**: more moving parts and a second source of truth for one service. The database already gives us transactions, uniqueness and row locking. A broker becomes worth it when several services consume the same events.
