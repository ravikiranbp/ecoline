-- Product discovery: typo-tolerant search, brands, filterable attributes and listing metrics.
-- pg_trgm is a trusted extension (PostgreSQL 13+), so the database owner can create it.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

ALTER TABLE products ADD COLUMN brand varchar(100) CHECK (brand IS NULL OR length(trim(brand)) > 0);
CREATE INDEX idx_products_name_trgm ON products USING gin (lower(name) gin_trgm_ops);
CREATE INDEX idx_products_brand ON products (brand) WHERE brand IS NOT NULL;

-- "Key: value" specification lines, kept in sync by the application on every product save.
CREATE TABLE product_attributes (
    product_id uuid NOT NULL REFERENCES products(id),
    name varchar(60) NOT NULL CHECK (length(trim(name)) > 0),
    value varchar(120) NOT NULL CHECK (length(trim(value)) > 0),
    PRIMARY KEY (product_id, name)
);
CREATE INDEX idx_product_attributes_name_value ON product_attributes (name, value);

INSERT INTO product_attributes (product_id, name, value)
SELECT DISTINCT ON (id, attr_name) id, attr_name, attr_value FROM (
    SELECT p.id, trim(split_part(line, ':', 1)) AS attr_name, trim(substr(line, strpos(line, ':') + 1)) AS attr_value
    FROM products p, regexp_split_to_table(p.specifications, E'\r?\n') AS line
    WHERE strpos(line, ':') > 1
) s
WHERE length(attr_name) BETWEEN 1 AND 60 AND length(attr_value) BETWEEN 1 AND 120
ORDER BY id, attr_name;

-- Listing signals pushed by other modules through the catalog's ProductMetrics API (real data only).
CREATE TABLE product_metrics (
    product_id uuid PRIMARY KEY REFERENCES products(id),
    rating_average numeric(2,1) CHECK (rating_average BETWEEN 1 AND 5),
    rating_count integer NOT NULL DEFAULT 0 CHECK (rating_count >= 0),
    sold_30d integer NOT NULL DEFAULT 0 CHECK (sold_30d >= 0),
    best_seller boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((rating_count = 0) = (rating_average IS NULL))
);
CREATE INDEX idx_product_metrics_sold ON product_metrics (sold_30d DESC);

CREATE TRIGGER product_attributes_cache_revision AFTER INSERT OR UPDATE OR DELETE ON product_attributes
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
CREATE TRIGGER product_metrics_cache_revision AFTER INSERT OR UPDATE OR DELETE ON product_metrics
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();