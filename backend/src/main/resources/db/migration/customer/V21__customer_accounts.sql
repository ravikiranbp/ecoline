CREATE TABLE customer_accounts (
    id uuid PRIMARY KEY,
    display_name varchar(200) NOT NULL CHECK (length(trim(display_name)) > 0),
    email varchar(254),
    phone varchar(20),
    email_verified boolean NOT NULL DEFAULT false,
    phone_verified boolean NOT NULL DEFAULT false,
    password_hash varchar(255) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    security_version bigint NOT NULL DEFAULT 0 CHECK (security_version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (email IS NOT NULL OR phone IS NOT NULL),
    CHECK (NOT email_verified OR email IS NOT NULL),
    CHECK (NOT phone_verified OR phone IS NOT NULL),
    CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{7,14}$')
);

CREATE UNIQUE INDEX idx_customer_email ON customer_accounts (lower(email)) WHERE email IS NOT NULL;
CREATE UNIQUE INDEX idx_customer_phone ON customer_accounts (phone) WHERE phone IS NOT NULL;

CREATE TABLE customer_sessions (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    customer_id uuid NOT NULL REFERENCES customer_accounts(id),
    security_version bigint NOT NULL,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_customer_sessions_expiry ON customer_sessions (expires_at);

CREATE TABLE customer_login_limits (
    kind varchar(20) NOT NULL CHECK (kind IN ('IP', 'IDENTIFIER')),
    key_hash bytea NOT NULL CHECK (octet_length(key_hash) = 32),
    attempts timestamptz[] NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (kind, key_hash)
);
CREATE INDEX idx_customer_login_limits_updated ON customer_login_limits (updated_at);
