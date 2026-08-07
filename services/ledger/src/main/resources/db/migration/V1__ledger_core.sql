-- Switchyard ledger — core schema (Phase 0).
--
-- Design rules enforced HERE, in the database, not only in the application:
--   * ledger_transaction and posting are append-only (triggers reject UPDATE/DELETE)
--   * every transaction balances: sum(debits) == sum(credits) per currency,
--     checked by a deferred constraint trigger at commit time
--   * posting currency must match the account currency
--   * holds are stateful (ACTIVE -> CAPTURED/RELEASED/EXPIRED) but their
--     identity fields are immutable and rows can never be deleted
--
-- Money is stored as bigint minor units (paise, cents) with an ISO 4217 code.

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ---------------------------------------------------------------------------
-- accounts
-- ---------------------------------------------------------------------------
CREATE TABLE account (
    id                       uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    code                     text        NOT NULL UNIQUE,
    name                     text        NOT NULL,
    type                     text        NOT NULL
        CHECK (type IN ('ASSET', 'LIABILITY', 'INCOME', 'EXPENSE', 'EQUITY')),
    currency                 char(3)     NOT NULL,
    -- Internal clearing/suspense accounts may run a negative available
    -- balance; customer-facing accounts must not (invariant 6).
    allow_negative_available boolean     NOT NULL DEFAULT false,
    created_at               timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- transactions & postings (the append-only event log)
-- ---------------------------------------------------------------------------
CREATE TABLE ledger_transaction (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    seq             bigint      GENERATED ALWAYS AS IDENTITY UNIQUE,
    idempotency_key text        NOT NULL UNIQUE,
    -- Hash of the semantic request payload. A replay with the same key but a
    -- different hash is a client bug and must be rejected, not deduplicated.
    request_hash    text        NOT NULL,
    description     text,
    occurred_at     timestamptz NOT NULL DEFAULT now(),
    recorded_at     timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE posting (
    id             uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    seq            bigint  GENERATED ALWAYS AS IDENTITY UNIQUE,
    transaction_id uuid    NOT NULL REFERENCES ledger_transaction (id),
    account_id     uuid    NOT NULL REFERENCES account (id),
    direction      text    NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor   bigint  NOT NULL CHECK (amount_minor > 0),
    currency       char(3) NOT NULL
);

CREATE INDEX posting_account_seq_idx ON posting (account_id, seq);
CREATE INDEX posting_transaction_idx ON posting (transaction_id);

-- ---------------------------------------------------------------------------
-- holds (authorization holds — NOT postings; tracked separately by design)
-- ---------------------------------------------------------------------------
CREATE TABLE hold (
    id                     uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key        text        NOT NULL UNIQUE,
    request_hash           text        NOT NULL,
    account_id             uuid        NOT NULL REFERENCES account (id),
    amount_minor           bigint      NOT NULL CHECK (amount_minor > 0),
    currency               char(3)     NOT NULL,
    status                 text        NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'CAPTURED', 'RELEASED', 'EXPIRED')),
    created_at             timestamptz NOT NULL DEFAULT now(),
    expires_at             timestamptz,
    finalized_at           timestamptz,
    capture_transaction_id uuid        REFERENCES ledger_transaction (id),
    CHECK (status = 'ACTIVE' OR finalized_at IS NOT NULL),
    CHECK (capture_transaction_id IS NULL OR status = 'CAPTURED')
);

CREATE INDEX hold_account_active_idx ON hold (account_id) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------------------
-- materialized running balances (invariant 5 proves these are derivable
-- from the posting log alone; they exist for O(1) reads and to give
-- serializable isolation a genuine contention point)
-- ---------------------------------------------------------------------------
CREATE TABLE account_balance (
    account_id   uuid        PRIMARY KEY REFERENCES account (id),
    -- Sign convention: positive means "normal side" of the account
    -- (debit-normal for ASSET/EXPENSE, credit-normal for the rest).
    posted_minor bigint      NOT NULL DEFAULT 0,
    held_minor   bigint      NOT NULL DEFAULT 0 CHECK (held_minor >= 0),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- append-only enforcement
-- ---------------------------------------------------------------------------
CREATE FUNCTION ledger_forbid_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger records are append-only: % on % is forbidden',
        TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'raise_exception';
END;
$$;

CREATE TRIGGER ledger_transaction_append_only
    BEFORE UPDATE OR DELETE ON ledger_transaction
    FOR EACH ROW EXECUTE FUNCTION ledger_forbid_change();

CREATE TRIGGER posting_append_only
    BEFORE UPDATE OR DELETE ON posting
    FOR EACH ROW EXECUTE FUNCTION ledger_forbid_change();

-- Holds may change status, but never identity, and rows are never deleted.
CREATE FUNCTION hold_guard_update() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'hold rows are never deleted';
    END IF;
    IF NEW.id              IS DISTINCT FROM OLD.id
       OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
       OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
       OR NEW.account_id   IS DISTINCT FROM OLD.account_id
       OR NEW.amount_minor IS DISTINCT FROM OLD.amount_minor
       OR NEW.currency     IS DISTINCT FROM OLD.currency
       OR NEW.created_at   IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'hold identity fields are immutable';
    END IF;
    IF OLD.status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'hold % is already finalized (%)', OLD.id, OLD.status;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER hold_guard
    BEFORE UPDATE OR DELETE ON hold
    FOR EACH ROW EXECUTE FUNCTION hold_guard_update();

-- ---------------------------------------------------------------------------
-- balanced-transaction enforcement (invariant 1), deferred to commit so a
-- transaction's postings can be inserted row by row
-- ---------------------------------------------------------------------------
CREATE FUNCTION posting_check_balanced() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    bad record;
    n   integer;
BEGIN
    SELECT count(*) INTO n FROM posting WHERE transaction_id = NEW.transaction_id;
    IF n < 2 THEN
        RAISE EXCEPTION 'transaction % must have at least two postings', NEW.transaction_id;
    END IF;

    SELECT p.currency,
           sum(p.amount_minor) FILTER (WHERE p.direction = 'DEBIT')  AS debits,
           sum(p.amount_minor) FILTER (WHERE p.direction = 'CREDIT') AS credits
    INTO bad
    FROM posting p
    WHERE p.transaction_id = NEW.transaction_id
    GROUP BY p.currency
    HAVING coalesce(sum(p.amount_minor) FILTER (WHERE p.direction = 'DEBIT'), 0)
        <> coalesce(sum(p.amount_minor) FILTER (WHERE p.direction = 'CREDIT'), 0)
    LIMIT 1;

    IF FOUND THEN
        RAISE EXCEPTION
            'transaction % is unbalanced in %: debits=% credits=%',
            NEW.transaction_id, bad.currency, bad.debits, bad.credits;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER posting_balanced
    AFTER INSERT ON posting
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION posting_check_balanced();

-- ---------------------------------------------------------------------------
-- currency consistency: a posting's currency must match its account's
-- ---------------------------------------------------------------------------
CREATE FUNCTION posting_check_currency() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    acct_currency char(3);
BEGIN
    SELECT currency INTO acct_currency FROM account WHERE id = NEW.account_id;
    IF acct_currency IS DISTINCT FROM NEW.currency THEN
        RAISE EXCEPTION
            'posting currency % does not match account currency %',
            NEW.currency, acct_currency;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER posting_currency
    BEFORE INSERT ON posting
    FOR EACH ROW EXECUTE FUNCTION posting_check_currency();
