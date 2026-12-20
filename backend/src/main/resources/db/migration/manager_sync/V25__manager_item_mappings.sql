CREATE TABLE manager_item_mappings (
    product_id uuid PRIMARY KEY REFERENCES products(id),
    manager_item_key uuid NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
