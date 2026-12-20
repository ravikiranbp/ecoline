CREATE INDEX idx_notification_status_id ON notification_outbox (sync_status, id);
