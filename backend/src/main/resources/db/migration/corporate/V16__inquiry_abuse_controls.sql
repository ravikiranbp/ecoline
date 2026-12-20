CREATE TABLE corporate_inquiry_rate_limits (
    client_address inet PRIMARY KEY,
    attempts timestamptz[] NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_corporate_inquiry_rate_limits_updated
    ON corporate_inquiry_rate_limits (updated_at);

CREATE TABLE corporate_inquiry_deduplication (
    fingerprint bytea PRIMARY KEY CHECK (octet_length(fingerprint) = 32),
    expires_at timestamptz NOT NULL
);

CREATE INDEX idx_corporate_inquiry_deduplication_expires
    ON corporate_inquiry_deduplication (expires_at);
