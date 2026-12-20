CREATE TABLE users (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE,
    password_hash text NOT NULL,
    display_name varchar(200) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (email = lower(email)),
    CHECK (length(trim(display_name)) > 0)
);

CREATE TABLE roles (
    code varchar(20) PRIMARY KEY,
    CHECK (code IN ('ADMIN', 'MANAGER', 'ASSOCIATE'))
);

INSERT INTO roles (code) VALUES ('ADMIN'), ('MANAGER'), ('ASSOCIATE');

CREATE TABLE user_roles (
    user_id uuid NOT NULL REFERENCES users(id),
    role_code varchar(20) NOT NULL REFERENCES roles(code),
    PRIMARY KEY (user_id, role_code)
);
