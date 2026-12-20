CREATE TABLE catalog_cache_revision (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    revision bigint NOT NULL DEFAULT 0
);

INSERT INTO catalog_cache_revision (singleton) VALUES (true);

CREATE FUNCTION bump_catalog_cache_revision() RETURNS trigger AS $$
BEGIN
    UPDATE catalog_cache_revision SET revision = revision + 1 WHERE singleton;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER categories_cache_revision AFTER INSERT OR UPDATE OR DELETE ON categories
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
CREATE TRIGGER products_cache_revision AFTER INSERT OR UPDATE OR DELETE ON products
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
CREATE TRIGGER prices_cache_revision AFTER INSERT OR UPDATE OR DELETE ON product_prices
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
CREATE TRIGGER images_cache_revision AFTER INSERT OR UPDATE OR DELETE ON product_images
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
