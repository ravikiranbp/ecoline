CREATE TABLE checkout_rate_limits (
    client_address inet PRIMARY KEY,
    attempts timestamptz[] NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_checkout_rate_limits_updated ON checkout_rate_limits (updated_at);

ALTER TABLE orders ADD COLUMN reservation_expires_at timestamptz;

UPDATE orders SET reservation_expires_at = CASE
    WHEN order_status = 'AWAITING_PAYMENT_LINK' THEN now() + interval '30 minutes'
    WHEN order_status = 'PAYMENT_LINK_SENT' THEN now() + interval '24 hours'
    ELSE NULL END;

ALTER TABLE orders ADD CONSTRAINT orders_open_reservation_expiry CHECK (
    (order_status IN ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT')) = (reservation_expires_at IS NOT NULL)
);
CREATE INDEX idx_orders_reservation_expiry ON orders (reservation_expires_at, id)
    WHERE reservation_expires_at IS NOT NULL;

ALTER TABLE notification_outbox DROP CONSTRAINT notification_outbox_sync_status_check;
ALTER TABLE notification_outbox ADD CONSTRAINT notification_outbox_sync_status_check CHECK
    (sync_status IN ('PENDING', 'IN_PROGRESS', 'RETRY', 'DELIVERED', 'DEAD_LETTER', 'UNCERTAIN', 'CANCELLED'));

ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_action_deltas;
ALTER TABLE inventory_ledger ADD CONSTRAINT inventory_ledger_action_deltas CHECK (
    (action = 'ADJUSTMENT' AND on_hand_delta <> 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NULL)
    OR (action = 'RESERVE' AND on_hand_delta = 0 AND reserved_delta > 0 AND actor_user_id IS NULL AND order_id IS NOT NULL)
    OR (action = 'CONFIRM' AND on_hand_delta < 0 AND reserved_delta = on_hand_delta AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RELEASE' AND on_hand_delta = 0 AND reserved_delta < 0 AND order_id IS NOT NULL)
);
