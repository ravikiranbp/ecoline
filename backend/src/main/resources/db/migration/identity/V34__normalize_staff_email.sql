-- Store staff emails trimmed and lower-case however they are written (application, SQL console or import),
-- so "Admin@EuroLine.com " is saved as "admin@euroline.com". BEFORE triggers run ahead of CHECK constraints.
CREATE FUNCTION normalize_user_email() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.email := lower(trim(NEW.email));
    RETURN NEW;
END;
$$;

CREATE TRIGGER users_normalize_email BEFORE INSERT OR UPDATE OF email ON users
    FOR EACH ROW EXECUTE FUNCTION normalize_user_email();
