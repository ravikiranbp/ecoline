-- Structured delivery address captured at checkout (area, block, street, avenue, house, floor, flat, directions,
-- optional shared location). The readable address text stays in orders.address for staff and notifications.
ALTER TABLE orders ADD COLUMN delivery_address jsonb
    CHECK (delivery_address IS NULL OR jsonb_typeof(delivery_address) = 'object');
