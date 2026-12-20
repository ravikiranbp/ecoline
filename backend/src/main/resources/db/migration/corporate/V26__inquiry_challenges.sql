CREATE TABLE corporate_inquiry_challenges (
    id uuid PRIMARY KEY,
    client_address inet NOT NULL,
    answer_hash bytea NOT NULL CHECK (octet_length(answer_hash) = 32),
    expires_at timestamptz NOT NULL
);
CREATE INDEX idx_corporate_inquiry_challenges_expiry ON corporate_inquiry_challenges (expires_at);
