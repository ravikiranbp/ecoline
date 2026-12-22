-- Store customer emails trimmed and lower-case. Lookups already compare lower(email) and the
-- unique index is on lower(email), so normalising existing rows cannot create duplicates.
CREATE FUNCTION normalize_customer_email() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.email := lower(trim(NEW.email));
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_accounts_normalize_email BEFORE INSERT OR UPDATE OF email ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION normalize_customer_email();

UPDATE customer_accounts SET email = email WHERE email <> lower(trim(email));
