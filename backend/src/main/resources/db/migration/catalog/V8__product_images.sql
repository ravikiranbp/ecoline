CREATE TABLE product_images (
    id uuid PRIMARY KEY,
    product_id uuid NOT NULL REFERENCES products(id),
    storage_key varchar(100) NOT NULL UNIQUE,
    alt_text varchar(500) NOT NULL,
    sort_order integer NOT NULL DEFAULT 0,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_product_images_product_sort
    ON product_images (product_id, active, sort_order, id);
