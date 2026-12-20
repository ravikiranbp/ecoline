CREATE TABLE image_upload_reservations (
    storage_key varchar(100) PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '10 minutes'
);

CREATE INDEX idx_image_upload_reservations_expiry
    ON image_upload_reservations (expires_at);
