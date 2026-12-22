CREATE TABLE product_reviews (
    id uuid PRIMARY KEY,
    product_id uuid NOT NULL REFERENCES products(id),
    customer_id uuid NOT NULL REFERENCES customer_accounts(id),
    author_name varchar(60) NOT NULL CHECK (length(trim(author_name)) > 0),
    rating smallint NOT NULL CHECK (rating BETWEEN 1 AND 5),
    title varchar(120) NOT NULL CHECK (length(trim(title)) > 0),
    body varchar(2000) NOT NULL CHECK (length(trim(body)) > 0),
    status varchar(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    moderated_at timestamptz,
    moderated_by uuid REFERENCES users(id),
    UNIQUE (product_id, customer_id),
    CHECK ((status = 'PENDING') = (moderated_at IS NULL)),
    CHECK ((status = 'PENDING') = (moderated_by IS NULL))
);

CREATE INDEX idx_product_reviews_approved ON product_reviews (product_id, created_at DESC, id DESC)
    WHERE status = 'APPROVED';
CREATE INDEX idx_product_reviews_moderation ON product_reviews (status, created_at, id);