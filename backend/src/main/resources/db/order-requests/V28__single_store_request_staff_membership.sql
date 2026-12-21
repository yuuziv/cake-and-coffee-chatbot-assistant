-- Operator assignment only: no seed, role, permission or privileged user grants.
CREATE TABLE order_request_staff_memberships (
 user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE RESTRICT,
 store_id UUID NOT NULL REFERENCES order_request_single_store(store_id) ON DELETE RESTRICT,
 active BOOLEAN NOT NULL DEFAULT false,
 assignment_note TEXT NOT NULL CHECK(length(btrim(assignment_note)) BETWEEN 1 AND 240),
 assigned_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE FUNCTION order_request_membership_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' OR ROW(NEW.user_id,NEW.store_id,NEW.assigned_at) IS DISTINCT FROM ROW(OLD.user_id,OLD.store_id,OLD.assigned_at) THEN
  RAISE EXCEPTION 'Membership identity is immutable; revoke explicitly' USING ERRCODE='23514';
 END IF;
 NEW.updated_at=clock_timestamp();
 RETURN NEW;
END $$;
CREATE TRIGGER order_request_membership_guard BEFORE UPDATE OR DELETE ON order_request_staff_memberships
 FOR EACH ROW EXECUTE FUNCTION order_request_membership_guard();
CREATE TRIGGER order_request_membership_no_truncate BEFORE TRUNCATE ON order_request_staff_memberships
 FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
