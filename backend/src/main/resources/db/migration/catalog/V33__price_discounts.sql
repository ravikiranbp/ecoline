-- Price discounts maintained by staff. Product-level or category-level (category rules include all subcategories),
-- per channel, percentage or fixed amount per unit, with an optional schedule. When several rules apply, the lowest
-- resulting price wins; list prices in product_prices are never changed.
CREATE TABLE price_discounts (
    id uuid PRIMARY KEY,
    scope varchar(20) NOT NULL CHECK (scope IN ('PRODUCT', 'CATEGORY')),
    product_id uuid REFERENCES products(id),
    category_id uuid REFERENCES categories(id),
    channel varchar(20) NOT NULL CHECK (channel IN ('RETAIL', 'CORPORATE', 'BOTH')),
    kind varchar(20) NOT NULL CHECK (kind IN ('PERCENT', 'AMOUNT')),
    value numeric(12,3) NOT NULL CHECK (value > 0),
    label varchar(60) CHECK (label IS NULL OR length(trim(label)) > 0),
    starts_at timestamptz,
    ends_at timestamptz,
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((scope = 'PRODUCT' AND product_id IS NOT NULL AND category_id IS NULL)
        OR (scope = 'CATEGORY' AND category_id IS NOT NULL AND product_id IS NULL)),
    CHECK (kind <> 'PERCENT' OR value <= 100),
    CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at)
);
CREATE INDEX idx_price_discounts_product ON price_discounts (product_id) WHERE product_id IS NOT NULL;
CREATE INDEX idx_price_discounts_category ON price_discounts (category_id) WHERE category_id IS NOT NULL;

-- Best currently running discount for one list price; empty when none applies.
CREATE FUNCTION best_price_discount(p_product uuid, p_channel varchar, p_price numeric)
RETURNS TABLE (unit_price numeric(12,3), discount_id uuid, label varchar)
LANGUAGE sql STABLE AS $$
    WITH RECURSIVE ancestors AS (
        SELECT c.id, c.parent_id FROM products p JOIN categories c ON c.id = p.category_id WHERE p.id = p_product
        UNION ALL
        SELECT c.id, c.parent_id FROM categories c JOIN ancestors a ON c.id = a.parent_id
    ), candidates AS (
        SELECT d.id, d.label, d.scope,
               CASE d.kind WHEN 'PERCENT' THEN round(p_price * (100 - d.value) / 100, 3)
                           ELSE greatest(p_price - d.value, 0) END AS price
        FROM price_discounts d
        WHERE d.active AND d.channel IN (p_channel, 'BOTH')
          AND (d.starts_at IS NULL OR d.starts_at <= now()) AND (d.ends_at IS NULL OR d.ends_at > now())
          AND (d.product_id = p_product OR d.category_id IN (SELECT id FROM ancestors))
    )
    SELECT price, id, label FROM candidates WHERE price < p_price
    ORDER BY price, (scope = 'PRODUCT') DESC, id LIMIT 1
$$;

CREATE FUNCTION discounted_unit_price(p_product uuid, p_channel varchar, p_price numeric)
RETURNS numeric(12,3) LANGUAGE sql STABLE AS $$
    SELECT coalesce((SELECT unit_price FROM best_price_discount(p_product, p_channel, p_price)), p_price)
$$;

CREATE TRIGGER price_discounts_cache_revision AFTER INSERT OR UPDATE OR DELETE ON price_discounts
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
