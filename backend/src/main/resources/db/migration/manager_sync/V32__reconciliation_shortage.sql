-- Stock-master mode: Manager.io reports fewer units than are reserved for unpaid website orders.
ALTER TABLE manager_stock_reconciliation DROP CONSTRAINT manager_stock_reconciliation_status_check;
ALTER TABLE manager_stock_reconciliation ADD CONSTRAINT manager_stock_reconciliation_status_check CHECK (
    status IN ('IN_SYNC', 'SUSPECTED', 'DRIFT', 'MISSING_IN_MANAGER', 'SKIPPED_PENDING_SYNC', 'RESERVED_EXCEEDS_MANAGER'));