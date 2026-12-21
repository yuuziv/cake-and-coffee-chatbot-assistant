-- No region, fee, COD approval or capability is inferred/seeded by this migration.
CREATE TABLE customer_delivery_zones (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),
 province_or_city TEXT NOT NULL CHECK(length(province_or_city) BETWEEN 1 AND 120),
 ward_or_commune TEXT NOT NULL CHECK(length(ward_or_commune) BETWEEN 1 AND 120),
 fee_vnd BIGINT NOT NULL CHECK(fee_vnd>=0),active BOOLEAN NOT NULL DEFAULT false,
 cod_enabled BOOLEAN NOT NULL DEFAULT false,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 operator_reference TEXT NOT NULL CHECK(length(btrim(operator_reference)) BETWEEN 3 AND 240),
 UNIQUE(store_id,province_or_city,ward_or_commune)
);
CREATE FUNCTION customer_delivery_zone_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.store_id) IS DISTINCT FROM ROW(OLD.id,OLD.store_id) OR NEW.version<>OLD.version+1
 THEN RAISE EXCEPTION 'Delivery policy identity/version required' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER customer_delivery_zone_guard BEFORE UPDATE OR DELETE ON customer_delivery_zones FOR EACH ROW EXECUTE FUNCTION customer_delivery_zone_guard();
CREATE TABLE customer_checkout_quotes (
 id UUID PRIMARY KEY,customer_id UUID NOT NULL REFERENCES users(id),store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),
 cart_id UUID NOT NULL REFERENCES carts(id),cart_version BIGINT NOT NULL,
 fulfillment TEXT NOT NULL CHECK(fulfillment IN ('PICKUP','DELIVERY')),address_id UUID REFERENCES customer_addresses(id),address_version BIGINT,
 address_snapshot JSONB,zone_id UUID REFERENCES customer_delivery_zones(id),zone_version BIGINT,
 subtotal_vnd BIGINT NOT NULL CHECK(subtotal_vnd>=0),fee_vnd BIGINT NOT NULL CHECK(fee_vnd>=0),total_vnd BIGINT NOT NULL CHECK(total_vnd=subtotal_vnd+fee_vnd),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),expires_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()+interval '5 minutes',
 CHECK((fulfillment='PICKUP' AND address_id IS NULL AND address_snapshot IS NULL AND zone_id IS NULL AND fee_vnd=0)
 OR (fulfillment='DELIVERY' AND address_id IS NOT NULL AND address_version IS NOT NULL AND address_snapshot IS NOT NULL AND zone_id IS NOT NULL AND zone_version IS NOT NULL))
);
CREATE INDEX customer_quote_owner_rate ON customer_checkout_quotes(customer_id,created_at);
CREATE TRIGGER customer_quote_immutable BEFORE UPDATE OR DELETE ON customer_checkout_quotes FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
ALTER TABLE order_requests ADD COLUMN quote_id UUID REFERENCES customer_checkout_quotes(id),
 ADD COLUMN delivery_fee_vnd BIGINT NOT NULL DEFAULT 0 CHECK(delivery_fee_vnd>=0),
 ADD COLUMN subtotal_vnd BIGINT GENERATED ALWAYS AS (total_vnd-delivery_fee_vnd) STORED CHECK(subtotal_vnd>=0),
 ADD COLUMN delivery_snapshot JSONB;
DO $$ DECLARE c RECORD; BEGIN
 FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='order_requests'::regclass AND contype='c'
 AND (pg_get_constraintdef(oid) LIKE '%fulfillment%' OR pg_get_constraintdef(oid) LIKE '%intended_payment_method%') LOOP EXECUTE format('ALTER TABLE order_requests DROP CONSTRAINT %I',c.conname);END LOOP;
END $$;
ALTER TABLE order_requests ADD CHECK(total_vnd=subtotal_vnd+delivery_fee_vnd),
 ADD CHECK((fulfillment='PICKUP' AND intended_payment_method='CASH_AT_COUNTER' AND delivery_fee_vnd=0 AND delivery_snapshot IS NULL)
 OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND delivery_snapshot IS NOT NULL AND quote_id IS NOT NULL));
CREATE OR REPLACE FUNCTION order_request_header_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.store_scope,NEW.cart_id,NEW.cart_version,NEW.total_vnd,NEW.currency,NEW.fulfillment,NEW.cart_captured_at,NEW.created_at,NEW.line_count,NEW.quote_id,NEW.delivery_fee_vnd,NEW.delivery_snapshot,NEW.intended_payment_method)
 IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.store_scope,OLD.cart_id,OLD.cart_version,OLD.total_vnd,OLD.currency,OLD.fulfillment,OLD.cart_captured_at,OLD.created_at,OLD.line_count,OLD.quote_id,OLD.delivery_fee_vnd,OLD.delivery_snapshot,OLD.intended_payment_method)
 OR OLD.state<>'UNADMITTED' OR NEW.state NOT IN ('CUSTOMER_CANCELLED','STORE_DECLINED','ACCEPTED_AWAITING_PAYMENT') OR NEW.version<>OLD.version+1 THEN
  RAISE EXCEPTION 'Only an explicit terminal intake decision is allowed' USING ERRCODE='23514'; END IF;RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (SELECT count(*) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.line_count OR (SELECT coalesce(sum(quantity::numeric*unit_price_vnd),0) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.subtotal_vnd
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

CREATE OR REPLACE FUNCTION order_request_line_complete_v35() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE r order_requests; BEGIN
 SELECT * INTO STRICT r FROM order_requests WHERE id=NEW.request_id;
 IF (SELECT count(*) FROM order_request_lines WHERE request_id=r.id)<>r.line_count
 OR (SELECT coalesce(sum(quantity::numeric*unit_price_vnd),0) FROM order_request_lines WHERE request_id=r.id)<>r.subtotal_vnd
 OR (SELECT coalesce(sum(quantity),0) FROM order_request_lines WHERE request_id=r.id)>50 THEN
 RAISE EXCEPTION 'Complete bounded immutable multi-line snapshot required' USING ERRCODE='23514';END IF;RETURN NEW;END $$;

