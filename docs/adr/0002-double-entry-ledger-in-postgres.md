# 2. Double-entry ledger with rules enforced by PostgreSQL

Status: accepted

## Context

A `payments` table with a status column says what happened to each payment, but not where the money is. Questions like "how much did `bladiq` earn this month after refunds?" or "how much should Stripe hold for us?" need a model of balances that cannot silently drift.

## Decision

Every money movement is a journal entry made of lines that debit or credit accounts. Per currency, the debits of an entry equal its credits. Accounts have a type (asset, revenue, contra-revenue, expense, liability) that decides which side increases them.

The rules are enforced twice:
1. in Java, when the entry is built (`JournalEntryRequest`);
2. in PostgreSQL:
   - a `DEFERRABLE INITIALLY DEFERRED` constraint trigger checks each entry when the transaction commits, so lines can be inserted one by one;
   - triggers reject `UPDATE` and `DELETE` on ledger tables: history is append-only, and mistakes are fixed with reversing entries;
   - `amount > 0` and the direction column keep signs unambiguous.

Each entry has a unique `idempotency_key` derived from the business fact, for example `stripe:payment_intent:pi_123:succeeded` or `stripe:payment_intent:pi_123:refunded-total:3000`. Posting the same key again returns the existing entry.

## Consequences

- The trial balance (sum of debits = sum of credits per currency) is always true, and the API exposes it.
- Balances come from summing lines. With much more data this would need periodic balance snapshots; at our volume a sum over indexed lines is fast.
- Refunds are booked from the cumulative `amount_refunded` on the charge. Booking only the difference makes duplicated or out-of-order refund events harmless.
- Database triggers are less visible than Java code. The migration file documents them, and integration tests prove they work by bypassing the application with raw SQL.
