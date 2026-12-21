-- No seeds: an operator must explicitly register and select the store.
-- Existing checkout_scopes require inventory/resource authority and are not store records.
CREATE TABLE order_request_single_store (
 singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK(singleton),
 store_id UUID NOT NULL UNIQUE,
 display_name TEXT NOT NULL CHECK(length(btrim(display_name)) BETWEEN 1 AND 160),
 active BOOLEAN NOT NULL DEFAULT false,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE FUNCTION order_request_store_identity_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' OR NEW.store_id IS DISTINCT FROM OLD.store_id THEN
  RAISE EXCEPTION 'Store identity cannot be replaced' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER order_request_store_identity_guard BEFORE UPDATE OR DELETE ON order_request_single_store
 FOR EACH ROW EXECUTE FUNCTION order_request_store_identity_guard();
CREATE TRIGGER order_request_store_no_truncate BEFORE TRUNCATE ON order_request_single_store
 FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
