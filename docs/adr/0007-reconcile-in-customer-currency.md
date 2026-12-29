# 7. Reconcile in the currency the customer paid; Stripe Connect is out of scope

Status: accepted

## Context

The ledger stores each payment in the currency the customer paid (the *presentment* currency, for example USD). Stripe's balance report is in the account's *settlement* currency (for example BRL). Each row carries both: `gross`, `fee` and `net` in settlement currency, and `customer_facing_amount` and `customer_facing_currency` in presentment currency.

The first real test-mode report (2026-12-29) showed the mismatch: both USD payments were reported as `AMOUNT_MISMATCH` because the parser compared BRL amounts with USD ledger amounts.

Stripe Connect is also in play for this project's Stripe account. Its events can carry an `account` field, and payments made on connected accounts have balance transactions on those accounts, not on the platform. The event handler does not read the `account` field, so such payments are booked to the platform ledger as if they were platform money. The platform balance report does not show their balance transactions.

## Decision

- Items are compared in the **customer-facing currency**. The parser reads `customer_facing_amount` and `customer_facing_currency` when the report has them, per row. Without them, or when a cell is empty, it falls back to `gross` and `currency`, which is only valid when the customer paid in the settlement currency. Otherwise the row is rejected with a clear message.
- Refund amounts are compared by magnitude. The report's sign for refunds is not relied on.
- **Totals** (gross, fees, net per currency) stay in the **settlement currency**. The API says so with `totalsBasis: "settlement"`.
- **Stripe Connect is out of scope.** The service books the platform's own balance. Payments made on connected accounts are not reconciled, and the event handler does not separate them. Supporting them needs the `account` field, an `account` column on payments and ledger accounts per connected account, and a report per account.

## Consequences

- A USD payment settled in BRL matches the ledger when the report has the customer-facing columns. The rule is covered by unit and integration tests.
- A report without the customer-facing columns still works for payments made in the settlement currency. For others it fails loudly, instead of reporting a false mismatch.
- Settlement totals and item amounts use different currencies. Clients must read `totalsBasis` before adding them up.
- Connected-account payments may appear in the ledger without being identifiable, and may show up as `MISSING_AT_PROVIDER` in a platform report. That is known and documented, not fixed.
