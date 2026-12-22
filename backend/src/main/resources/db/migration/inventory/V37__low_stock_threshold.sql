-- Per-product "low stock" level: the product counts as low stock when units sellable online are at or below it.
-- NULL uses the store-wide default (INVENTORY_LOW_STOCK_THRESHOLD, 3 units).
ALTER TABLE inventory ADD COLUMN low_stock_threshold integer
    CHECK (low_stock_threshold IS NULL OR low_stock_threshold BETWEEN 0 AND 1000000);
CREATE INDEX idx_inventory_updated ON inventory (updated_at DESC);
