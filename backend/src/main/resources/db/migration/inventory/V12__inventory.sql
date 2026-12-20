CREATE TABLE inventory (
    product_id uuid PRIMARY KEY REFERENCES products(id),
    on_hand_qty bigint NOT NULL DEFAULT 0 CHECK (on_hand_qty >= 0),
    reserved_qty bigint NOT NULL DEFAULT 0 CHECK (reserved_qty >= 0 AND reserved_qty <= on_hand_qty),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE inventory_ledger (
    id uuid PRIMARY KEY,
    product_id uuid NOT NULL REFERENCES products(id),
    actor_user_id uuid NOT NULL REFERENCES users(id),
    action varchar(30) NOT NULL CHECK (action = 'ADJUSTMENT'),
    on_hand_delta bigint NOT NULL CHECK (on_hand_delta <> 0),
    reserved_delta bigint NOT NULL DEFAULT 0 CHECK (reserved_delta = 0),
    on_hand_after bigint NOT NULL CHECK (on_hand_after >= 0),
    reserved_after bigint NOT NULL CHECK (reserved_after >= 0 AND reserved_after <= on_hand_after),
    reason text NOT NULL CHECK (length(trim(reason)) > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_inventory_ledger_product_created
    ON inventory_ledger (product_id, created_at DESC, id DESC);

CREATE FUNCTION reject_inventory_ledger_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'inventory ledger is append-only';
END;
$$;

CREATE TRIGGER inventory_ledger_append_only BEFORE UPDATE OR DELETE ON inventory_ledger
    FOR EACH ROW EXECUTE FUNCTION reject_inventory_ledger_mutation();
CREATE TRIGGER inventory_ledger_no_truncate BEFORE TRUNCATE ON inventory_ledger
    FOR EACH STATEMENT EXECUTE FUNCTION reject_inventory_ledger_mutation();
