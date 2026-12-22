-- Manager.io as stock master: an audited system action for external stock syncs, and a per-product online buffer
-- (units held back from website sale to cover shop sales that have not reached the website yet).
ALTER TABLE inventory ADD COLUMN online_buffer bigint NOT NULL DEFAULT 0 CHECK (online_buffer BETWEEN 0 AND 1000000);

ALTER TABLE inventory_ledger DROP CONSTRAINT inventory_ledger_action_deltas;
ALTER TABLE inventory_ledger ADD CONSTRAINT inventory_ledger_action_deltas CHECK (
    (action = 'ADJUSTMENT' AND on_hand_delta <> 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NULL)
    OR (action = 'RESERVE' AND on_hand_delta = 0 AND reserved_delta > 0 AND actor_user_id IS NULL AND order_id IS NOT NULL)
    OR (action = 'CONFIRM' AND on_hand_delta < 0 AND reserved_delta = on_hand_delta AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RECONFIRM' AND on_hand_delta < 0 AND reserved_delta = 0 AND actor_user_id IS NOT NULL AND order_id IS NOT NULL)
    OR (action = 'RELEASE' AND on_hand_delta = 0 AND reserved_delta < 0 AND order_id IS NOT NULL)
    OR (action = 'EXTERNAL_SYNC' AND on_hand_delta <> 0 AND reserved_delta = 0 AND actor_user_id IS NULL AND order_id IS NULL)
);