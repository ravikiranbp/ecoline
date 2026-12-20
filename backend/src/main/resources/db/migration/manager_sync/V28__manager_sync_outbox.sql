CREATE TABLE manager_sync_outbox (
    id uuid PRIMARY KEY,
    -- Deterministic Manager resource key: PUT /sales-invoice-form/{idempotency_key} on every attempt.
    idempotency_key uuid NOT NULL UNIQUE,
    operation varchar(40) NOT NULL CHECK (operation IN ('SALES_INVOICE_UPSERT')),
    source_id uuid NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    status varchar(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'IN_PROGRESS', 'RETRY', 'SUCCEEDED', 'DEAD_LETTER')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_owner varchar(200),
    lease_until timestamptz,
    last_http_status integer,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    CHECK ((status = 'IN_PROGRESS') = (lease_owner IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK ((status = 'SUCCEEDED') = (completed_at IS NOT NULL))
);
CREATE INDEX idx_manager_sync_outbox_due ON manager_sync_outbox (status, next_attempt_at, created_at);
CREATE INDEX idx_manager_sync_outbox_product_lines ON manager_sync_outbox USING gin ((payload -> 'lines') jsonb_path_ops);

-- Append-only integration ledger: one row per HTTP attempt.
CREATE TABLE manager_sync_attempts (
    id uuid PRIMARY KEY,
    outbox_id uuid NOT NULL REFERENCES manager_sync_outbox(id),
    attempt integer NOT NULL CHECK (attempt > 0),
    outcome varchar(20) NOT NULL CHECK (outcome IN ('SUCCEEDED', 'RETRY', 'DEAD_LETTER')),
    http_status integer,
    error text,
    duration_ms bigint NOT NULL CHECK (duration_ms >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_manager_sync_attempts_outbox ON manager_sync_attempts (outbox_id, attempt);

CREATE FUNCTION reject_manager_sync_attempt_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'manager_sync_attempts is append-only';
END;
$$;
CREATE TRIGGER manager_sync_attempts_append_only BEFORE UPDATE OR DELETE ON manager_sync_attempts
    FOR EACH ROW EXECUTE FUNCTION reject_manager_sync_attempt_mutation();
CREATE TRIGGER manager_sync_attempts_no_truncate BEFORE TRUNCATE ON manager_sync_attempts
    FOR EACH STATEMENT EXECUTE FUNCTION reject_manager_sync_attempt_mutation();

-- Latest reconciliation result per mapped product. Reporting only: never changes local stock.
CREATE TABLE manager_stock_reconciliation (
    product_id uuid PRIMARY KEY REFERENCES products(id),
    manager_item_key uuid NOT NULL,
    manager_qty numeric(18,3),
    local_qty bigint NOT NULL,
    status varchar(30) NOT NULL
        CHECK (status IN ('IN_SYNC', 'SUSPECTED', 'DRIFT', 'MISSING_IN_MANAGER', 'SKIPPED_PENDING_SYNC')),
    consecutive_mismatches integer NOT NULL DEFAULT 0 CHECK (consecutive_mismatches >= 0),
    first_mismatch_at timestamptz,
    last_checked_at timestamptz NOT NULL
);
CREATE INDEX idx_manager_stock_reconciliation_status ON manager_stock_reconciliation (status, product_id);
