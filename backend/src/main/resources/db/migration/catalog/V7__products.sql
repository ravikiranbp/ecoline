CREATE TABLE products (
    id uuid PRIMARY KEY,
    category_id uuid NOT NULL REFERENCES categories(id),
    sku varchar(100) NOT NULL UNIQUE,
    name varchar(300) NOT NULL,
    description text NOT NULL DEFAULT '',
    specifications text NOT NULL DEFAULT '',
    active boolean NOT NULL DEFAULT false,
    storefront_channel varchar(20) NOT NULL
        CHECK (storefront_channel IN ('RETAIL', 'CORPORATE', 'BOTH')),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (length(trim(sku)) > 0),
    CHECK (length(trim(name)) > 0)
);

CREATE INDEX idx_products_category_active_channel
    ON products (category_id, active, storefront_channel, id);

CREATE TABLE product_prices (
    product_id uuid NOT NULL REFERENCES products(id),
    channel varchar(20) NOT NULL CHECK (channel IN ('RETAIL', 'CORPORATE')),
    min_quantity integer NOT NULL CHECK (min_quantity > 0),
    unit_price numeric(12,3) NOT NULL CHECK (unit_price >= 0),
    PRIMARY KEY (product_id, channel, min_quantity)
);
