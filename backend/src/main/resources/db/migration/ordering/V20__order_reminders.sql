ALTER TABLE orders ADD COLUMN payment_link_sent_at timestamptz;
ALTER TABLE orders ADD COLUMN cancellation_reason varchar(30);

UPDATE orders SET payment_link_sent_at = now() - interval '1 hour'
    WHERE order_status = 'PAYMENT_LINK_SENT';
UPDATE orders SET cancellation_reason = 'UNKNOWN'
    WHERE order_status = 'CANCELLED';

ALTER TABLE orders ADD CONSTRAINT orders_payment_link_sent_at CHECK (
    order_status <> 'PAYMENT_LINK_SENT' OR payment_link_sent_at IS NOT NULL
);
ALTER TABLE orders ADD CONSTRAINT orders_cancellation_reason CHECK (
    (order_status = 'CANCELLED' AND cancellation_reason IS NOT NULL
        AND cancellation_reason IN ('UNKNOWN', 'STAFF_CANCELLED', 'EXPIRED'))
    OR (order_status <> 'CANCELLED' AND cancellation_reason IS NULL)
);
CREATE INDEX idx_orders_payment_reminder ON orders (payment_link_sent_at, id)
    WHERE order_status = 'PAYMENT_LINK_SENT';

ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_action_deltas;
ALTER TABLE inventory_ledger ADD CONSTRAINT inventory_ledger_action_deltas CHECK (
    (action = 'ADJUSTMENT' AND on_hand_delta <> 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NULL)
    OR (action = 'RESERVE' AND on_hand_delta = 0 AND reserved_delta > 0 AND actor_user_id IS NULL AND order_id IS NOT NULL)
    OR (action = 'CONFIRM' AND on_hand_delta < 0 AND reserved_delta = on_hand_delta AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RECONFIRM' AND on_hand_delta < 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RELEASE' AND on_hand_delta = 0 AND reserved_delta < 0 AND order_id IS NOT NULL)
);
