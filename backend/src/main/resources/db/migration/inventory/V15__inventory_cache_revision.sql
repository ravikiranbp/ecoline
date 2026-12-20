CREATE TRIGGER inventory_cache_revision AFTER INSERT OR UPDATE OR DELETE ON inventory
    FOR EACH STATEMENT EXECUTE FUNCTION bump_catalog_cache_revision();
