ALTER TABLE inventory_ledger ALTER COLUMN actor_user_id DROP NOT NULL;
ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_action_check;
ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_on_hand_delta_check;
ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_reserved_delta_check;
ALTER TABLE inventory_ledger ADD COLUMN order_id uuid REFERENCES orders(id);
ALTER TABLE inventory_ledger ADD CONSTRAINT inventory_ledger_action_deltas CHECK (
    (action = 'ADJUSTMENT' AND on_hand_delta <> 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NULL)
    OR (action = 'RESERVE' AND on_hand_delta = 0 AND reserved_delta > 0 AND actor_user_id IS NULL AND order_id IS NOT NULL)
    OR (action = 'CONFIRM' AND on_hand_delta < 0 AND reserved_delta = on_hand_delta AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RELEASE' AND on_hand_delta = 0 AND reserved_delta < 0 AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
);
CREATE INDEX idx_inventory_ledger_order ON inventory_ledger (order_id) WHERE order_id IS NOT NULL;
