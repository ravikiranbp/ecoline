CREATE TABLE corporate_inquiries (
    id uuid PRIMARY KEY,
    product_id uuid NOT NULL REFERENCES products(id),
    customer_name varchar(200) NOT NULL CHECK (length(trim(customer_name)) > 0),
    phone varchar(30) NOT NULL CHECK (length(trim(phone)) > 0),
    email varchar(254),
    message varchar(2000) NOT NULL CHECK (length(trim(message)) > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_corporate_inquiries_created ON corporate_inquiries (created_at DESC, id DESC);
