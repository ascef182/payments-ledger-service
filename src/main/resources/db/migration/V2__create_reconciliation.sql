CREATE TABLE reconciliation_runs (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    provider           TEXT        NOT NULL,
    file_name          TEXT        NOT NULL,
    period_from        TIMESTAMPTZ,
    period_to          TIMESTAMPTZ,
    provider_rows      INTEGER     NOT NULL,
    matched            INTEGER     NOT NULL,
    amount_mismatch    INTEGER     NOT NULL,
    missing_in_ledger  INTEGER     NOT NULL,
    missing_at_provider INTEGER    NOT NULL,
    totals             JSONB       NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE reconciliation_items (
    id                   BIGSERIAL PRIMARY KEY,
    run_id               UUID    NOT NULL REFERENCES reconciliation_runs (id) ON DELETE CASCADE,
    provider_payment_id  TEXT    NOT NULL,
    currency             CHAR(3),
    status               TEXT    NOT NULL
        CHECK (status IN ('MATCHED', 'AMOUNT_MISMATCH', 'MISSING_IN_LEDGER', 'MISSING_AT_PROVIDER')),
    provider_charged     BIGINT,
    provider_refunded    BIGINT,
    ledger_charged       BIGINT,
    ledger_refunded      BIGINT,
    detail               TEXT
);

CREATE INDEX ix_reconciliation_items_run ON reconciliation_items (run_id, status);
