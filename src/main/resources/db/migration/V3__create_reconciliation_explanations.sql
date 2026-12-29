-- Provider amounts in the settlement currency, per payment intent (null for runs stored before V3).
ALTER TABLE reconciliation_items
    ADD COLUMN settlement_currency CHAR(3),
    ADD COLUMN settlement_gross    BIGINT,
    ADD COLUMN settlement_fee      BIGINT;

-- One row per paid model call. Accepted rows are the cache (same item, model and facts hash).
-- Rejected rows are kept too: a call that returned unusable output still cost tokens and counts
-- toward the daily limit. Nothing here is ledger data; the model never writes to the ledger.
CREATE TABLE reconciliation_explanations (
    id                BIGSERIAL PRIMARY KEY,
    item_id           BIGINT      NOT NULL REFERENCES reconciliation_items (id) ON DELETE CASCADE,
    model             TEXT        NOT NULL,
    facts_hash        TEXT        NOT NULL,
    outcome           TEXT        NOT NULL CHECK (outcome IN ('ACCEPTED', 'REJECTED')),
    response          JSONB,
    rejection_reason  TEXT,
    input_tokens      INTEGER     NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens     INTEGER     NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_explanation_outcome CHECK (
        (outcome = 'ACCEPTED' AND response IS NOT NULL AND rejection_reason IS NULL)
        OR (outcome = 'REJECTED' AND response IS NULL AND rejection_reason IS NOT NULL))
);

-- At most one cached answer per item, model and facts version.
CREATE UNIQUE INDEX uq_explanation_accepted ON reconciliation_explanations (item_id, model, facts_hash)
    WHERE outcome = 'ACCEPTED';

-- The daily cap counts every paid call made since midnight UTC.
CREATE INDEX ix_explanations_created ON reconciliation_explanations (created_at);
