-- Append-only upgrade: retain old rows as line zero, preserve all snapshot JSON and references.
ALTER TABLE order_requests ADD COLUMN line_count INTEGER NOT NULL DEFAULT 1 CHECK(line_count BETWEEN 1 AND 20);
ALTER TABLE order_request_lines DROP CONSTRAINT order_request_lines_pkey;
ALTER TABLE order_request_lines ADD COLUMN line_no INTEGER NOT NULL DEFAULT 0 CHECK(line_no BETWEEN 0 AND 19);
ALTER TABLE order_request_lines ADD PRIMARY KEY(request_id,line_no);
DO $$ DECLARE c RECORD; BEGIN
 FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='order_request_lines'::regclass AND contype='c'
 AND (pg_get_constraintdef(oid) LIKE '%quantity%') LOOP
 EXECUTE format('ALTER TABLE order_request_lines DROP CONSTRAINT %I',c.conname);END LOOP;
END $$;
ALTER TABLE order_request_lines ADD CHECK(quantity BETWEEN 1 AND 50),
 ADD CHECK((snapshot->>'quantity') IS NOT DISTINCT FROM quantity::text);
CREATE TABLE mvp_option_boms (
 recipe_version_id UUID NOT NULL REFERENCES recipe_versions(id),option_value_id UUID NOT NULL REFERENCES option_values(id),
 ingredient_id UUID NOT NULL REFERENCES ingredients(id),unit_id UUID NOT NULL REFERENCES measurement_units(id),
 quantity NUMERIC NOT NULL CHECK(quantity>0 AND scale(quantity)<=6),
 PRIMARY KEY(recipe_version_id,option_value_id,ingredient_id)
);
-- This is explicit operator configuration. No inferred topping recipes or default rows.
CREATE OR REPLACE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (SELECT count(*) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.line_count OR (SELECT coalesce(sum(quantity::numeric*unit_price_vnd),0) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.total_vnd
 OR NOT EXISTS(SELECT 1 FROM order_request_receipts r WHERE r.request_id=NEW.id AND r.customer_id=NEW.customer_id)
 OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='ORDER_REQUEST' AND a.resource_ref=NEW.id::text
  AND a.actor_ref=CASE WHEN NEW.state='STORE_DECLINED' THEN NEW.declined_by::text WHEN NEW.state='ACCEPTED_AWAITING_PAYMENT' THEN NEW.accepted_by::text ELSE NEW.customer_id::text END
  AND a.outcome='SUCCESS' AND a.action=CASE NEW.state WHEN 'UNADMITTED' THEN 'ORDER_REQUEST_SUBMITTED'
    WHEN 'CUSTOMER_CANCELLED' THEN 'ORDER_REQUEST_CUSTOMER_CANCELLED' WHEN 'ACCEPTED_AWAITING_PAYMENT' THEN 'ORDER_REQUEST_ACCEPTED' ELSE 'ORDER_REQUEST_STORE_DECLINED' END
  AND (NEW.state<>'STORE_DECLINED' OR a.reason=NEW.decline_reason)) THEN
  RAISE EXCEPTION 'Request snapshot, receipt and audit must commit together' USING ERRCODE='23514';
 END IF;
 IF NEW.state='STORE_DECLINED' AND NOT EXISTS(SELECT 1 FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id
  WHERE m.user_id=NEW.declined_by AND m.store_id=NEW.store_id AND m.active AND m.can_decline AND u.status='ACTIVE'
  AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id
             WHERE ur.user_id=m.user_id AND p.code='ORDER_STORE_READ')) THEN
  RAISE EXCEPTION 'Current scoped decline authority required' USING ERRCODE='23514';
 END IF;
 IF NEW.state='ACCEPTED_AWAITING_PAYMENT' AND NOT EXISTS(SELECT 1 FROM mvp_orders o WHERE o.id=NEW.accepted_order_id AND o.request_id=NEW.id AND o.store_id=NEW.store_id AND o.customer_id=NEW.customer_id) THEN RAISE EXCEPTION 'Accepted request requires its order' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION order_request_line_complete_v35() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE r order_requests; BEGIN
 SELECT * INTO STRICT r FROM order_requests WHERE id=NEW.request_id;
 IF (SELECT count(*) FROM order_request_lines WHERE request_id=r.id)<>r.line_count
 OR (SELECT coalesce(sum(quantity::numeric*unit_price_vnd),0) FROM order_request_lines WHERE request_id=r.id)<>r.total_vnd
 OR (SELECT coalesce(sum(quantity),0) FROM order_request_lines WHERE request_id=r.id)>50 THEN
 RAISE EXCEPTION 'Complete bounded immutable multi-line snapshot required' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER order_request_lines_complete_v35 AFTER INSERT ON order_request_lines DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION order_request_line_complete_v35();
CREATE OR REPLACE FUNCTION order_request_header_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.store_scope,NEW.cart_id,NEW.cart_version,NEW.total_vnd,NEW.currency,NEW.fulfillment,NEW.cart_captured_at,NEW.created_at,NEW.line_count)
 IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.store_scope,OLD.cart_id,OLD.cart_version,OLD.total_vnd,OLD.currency,OLD.fulfillment,OLD.cart_captured_at,OLD.created_at,OLD.line_count)
 OR OLD.state<>'UNADMITTED' OR NEW.state NOT IN ('CUSTOMER_CANCELLED','STORE_DECLINED','ACCEPTED_AWAITING_PAYMENT') OR NEW.version<>OLD.version+1 THEN
  RAISE EXCEPTION 'Only an explicit terminal intake decision is allowed' USING ERRCODE='23514'; END IF;RETURN NEW;
END $$;
