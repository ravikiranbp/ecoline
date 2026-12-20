ALTER TABLE orders ADD COLUMN customer_id uuid REFERENCES customer_accounts(id);
CREATE INDEX idx_orders_customer ON orders (customer_id, id) WHERE customer_id IS NOT NULL;
