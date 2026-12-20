ALTER TABLE carts ALTER COLUMN guest_token_hash DROP NOT NULL;
ALTER TABLE carts ADD COLUMN customer_id uuid REFERENCES customer_accounts(id);
ALTER TABLE carts ADD CONSTRAINT carts_owner CHECK ((guest_token_hash IS NULL) <> (customer_id IS NULL));
CREATE UNIQUE INDEX idx_carts_active_customer ON carts (customer_id)
    WHERE customer_id IS NOT NULL AND status = 'ACTIVE';
CREATE INDEX idx_carts_customer_expiry ON carts (updated_at, id)
    WHERE customer_id IS NOT NULL AND status = 'ACTIVE';
