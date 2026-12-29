# 4. Money as integer minor units

Status: accepted

## Decision

Amounts are `long` in Java and `BIGINT` in PostgreSQL, in the currency's minor unit, exactly as Stripe sends them (`4900` = US$ 49.00, `1000` = ¥1000). Currency codes are validated against ISO 4217.

When parsing decimal reports, the number of decimals comes from the currency (`java.util.Currency#getDefaultFractionDigits`), and extra precision is rejected (`RoundingMode.UNNECESSARY`) instead of rounded.

## Consequences

- No floating-point errors, and sums are exact.
- One account holds one currency, so the ledger never adds dollars to reais.
- Formatting for humans is the client's job.
