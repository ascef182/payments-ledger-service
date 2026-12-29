-- Inbox: every webhook delivery we accept is stored here first.
-- The unique key (provider, event_id) is what makes duplicate deliveries harmless.
CREATE TABLE inbox_events (
    id               BIGSERIAL PRIMARY KEY,
    provider         TEXT        NOT NULL,
    event_id         TEXT        NOT NULL,
    event_type       TEXT        NOT NULL,
    livemode         BOOLEAN     NOT NULL DEFAULT FALSE,
    payload          JSONB       NOT NULL,
    status           TEXT        NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSED', 'IGNORED', 'FAILED', 'DEAD')),
    attempts         INTEGER     NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error       TEXT,
    received_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at     TIMESTAMPTZ,
    CONSTRAINT uq_inbox_provider_event UNIQUE (provider, event_id)
);

-- Workers only ever look for due work, so index exactly that.
CREATE INDEX ix_inbox_due ON inbox_events (next_attempt_at)
    WHERE status IN ('PENDING', 'FAILED');

CREATE TABLE payments (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    provider             TEXT        NOT NULL,
    provider_payment_id  TEXT        NOT NULL,
    provider_charge_id   TEXT,
    product              TEXT        NOT NULL,
    currency             CHAR(3)     NOT NULL,
    amount               BIGINT      NOT NULL CHECK (amount >= 0),
    refunded_amount      BIGINT      NOT NULL DEFAULT 0 CHECK (refunded_amount >= 0),
    status               TEXT        NOT NULL
        CHECK (status IN ('SUCCEEDED', 'FAILED', 'PARTIALLY_REFUNDED', 'REFUNDED')),
    provider_created_at  TIMESTAMPTZ NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_payment_provider_id UNIQUE (provider, provider_payment_id),
    CONSTRAINT ck_refund_not_above_amount CHECK (refunded_amount <= amount)
);

CREATE INDEX ix_payments_product_status ON payments (product, status);
CREATE INDEX ix_payments_provider_created ON payments (provider_created_at);

-- Chart of accounts. An account is identified by its code and currency:
-- we never mix currencies inside one account.
CREATE TABLE accounts (
    code        TEXT        NOT NULL,
    currency    CHAR(3)     NOT NULL,
    type        TEXT        NOT NULL
        CHECK (type IN ('ASSET', 'LIABILITY', 'REVENUE', 'CONTRA_REVENUE', 'EXPENSE')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (code, currency)
);

CREATE TABLE journal_entries (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key  TEXT        NOT NULL UNIQUE,
    description      TEXT        NOT NULL,
    payment_id       UUID REFERENCES payments (id),
    source_event_id  BIGINT REFERENCES inbox_events (id),
    occurred_at      TIMESTAMPTZ NOT NULL,
    recorded_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_journal_entries_payment ON journal_entries (payment_id);

-- Amounts are always positive integers in the currency's minor unit (cents).
-- The direction says which side of the account they go to.
CREATE TABLE ledger_lines (
    id            BIGSERIAL PRIMARY KEY,
    entry_id      UUID        NOT NULL REFERENCES journal_entries (id),
    account_code  TEXT        NOT NULL,
    currency      CHAR(3)     NOT NULL,
    direction     TEXT        NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount        BIGINT      NOT NULL CHECK (amount > 0),
    FOREIGN KEY (account_code, currency) REFERENCES accounts (code, currency)
);

CREATE INDEX ix_ledger_lines_entry ON ledger_lines (entry_id);
CREATE INDEX ix_ledger_lines_account ON ledger_lines (account_code, currency);

-- Guard 1: every journal entry must balance (debits = credits per currency)
-- and have at least two lines. The check is DEFERRED to commit time so the
-- application can insert the lines one by one inside a transaction.
CREATE FUNCTION assert_journal_entry_balanced() RETURNS TRIGGER AS $$
DECLARE
    line_count  INTEGER;
    unbalanced  INTEGER;
BEGIN
    SELECT count(*) INTO line_count FROM ledger_lines WHERE entry_id = NEW.entry_id;
    IF line_count < 2 THEN
        RAISE EXCEPTION 'journal entry % has % line(s); at least 2 are required', NEW.entry_id, line_count;
    END IF;

    SELECT count(*) INTO unbalanced FROM (
        SELECT currency
        FROM ledger_lines
        WHERE entry_id = NEW.entry_id
        GROUP BY currency
        HAVING sum(CASE WHEN direction = 'DEBIT' THEN amount ELSE -amount END) <> 0
    ) AS t;
    IF unbalanced > 0 THEN
        RAISE EXCEPTION 'journal entry % is not balanced', NEW.entry_id;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_journal_entry_balanced
    AFTER INSERT ON ledger_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_journal_entry_balanced();

-- Guard 2: the ledger is append-only. Mistakes are fixed with a new,
-- reversing entry, never by editing history.
CREATE FUNCTION reject_ledger_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'the ledger is append-only: % on % is not allowed', TG_OP, TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_journal_entries_append_only
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_mutation();

CREATE TRIGGER trg_ledger_lines_append_only
    BEFORE UPDATE OR DELETE ON ledger_lines
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_mutation();
