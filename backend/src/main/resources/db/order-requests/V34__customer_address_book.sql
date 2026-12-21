-- Owner-scoped address book; no default grants and no existing data rewritten.
CREATE TABLE customer_addresses (
 id UUID PRIMARY KEY, customer_id UUID NOT NULL REFERENCES users(id),
 recipient_name TEXT NOT NULL CHECK(length(recipient_name) BETWEEN 1 AND 120),
 recipient_phone TEXT NOT NULL CHECK(recipient_phone ~ '^(0[35789][0-9]{8}|[+]84[35789][0-9]{8})$'),
 province_or_city TEXT NOT NULL CHECK(length(province_or_city) BETWEEN 1 AND 120),
 ward_or_commune TEXT NOT NULL CHECK(length(ward_or_commune) BETWEEN 1 AND 120),
 district_or_area TEXT NOT NULL DEFAULT '' CHECK(length(district_or_area)<=120),
 detail_address TEXT NOT NULL CHECK(length(detail_address) BETWEEN 1 AND 500),
 note TEXT NOT NULL DEFAULT '' CHECK(length(note)<=500),
 is_default BOOLEAN NOT NULL DEFAULT false, active BOOLEAN NOT NULL DEFAULT true,
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(NOT is_default OR active),
 CHECK((recipient_name||province_or_city||ward_or_commune||district_or_area||detail_address||note) !~ '[[:cntrl:]]')
);
CREATE UNIQUE INDEX customer_address_one_default ON customer_addresses(customer_id) WHERE active AND is_default;
CREATE INDEX customer_address_owner ON customer_addresses(customer_id,active,id);
CREATE FUNCTION customer_address_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.customer_id,NEW.created_at) IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.created_at)
 OR NEW.version<>OLD.version+1 OR NOT OLD.active THEN RAISE EXCEPTION 'Address ownership/history/version immutable' USING ERRCODE='23514'; END IF;
 NEW.updated_at=clock_timestamp();RETURN NEW;END $$;
CREATE TRIGGER customer_address_guard BEFORE UPDATE OR DELETE ON customer_addresses FOR EACH ROW EXECUTE FUNCTION customer_address_guard();
