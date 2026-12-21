-- Normal request intake only. No admission/payment/inventory/production effects.
-- V12-V25 are reserved finite optional/source branches; never silently mix them.
DO $$ BEGIN
 IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE success AND version IS NOT NULL
            AND version NOT IN ('1','2','3','4','5','6','7','8','9','10','11')) THEN
  RAISE EXCEPTION 'Unadmitted requests require the normal V1-V11 baseline' USING ERRCODE='23514';
 END IF;
END $$;

CREATE TABLE order_requests (
 id UUID PRIMARY KEY,
 customer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 store_id UUID NOT NULL,
 store_scope UUID NOT NULL,
 cart_id UUID NOT NULL REFERENCES carts(id) ON DELETE RESTRICT,
 cart_version BIGINT NOT NULL CHECK(cart_version>=0),
 total_vnd BIGINT NOT NULL CHECK(total_vnd>=0),
 currency TEXT NOT NULL CHECK(currency='VND'),
 fulfillment TEXT NOT NULL CHECK(fulfillment='PICKUP'),
 state TEXT NOT NULL CHECK(state IN ('UNADMITTED','CUSTOMER_CANCELLED')),
 version BIGINT NOT NULL CHECK(version IN (0,1)),
 cart_captured_at TIMESTAMPTZ NOT NULL CHECK(isfinite(cart_captured_at)),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(created_at)),
 cancelled_at TIMESTAMPTZ,
 CHECK(cart_captured_at<=created_at),
 CHECK((state='UNADMITTED' AND version=0 AND cancelled_at IS NULL)
    OR (state='CUSTOMER_CANCELLED' AND version=1 AND cancelled_at IS NOT NULL
        AND isfinite(cancelled_at) AND cancelled_at>=created_at)),
 UNIQUE(customer_id,cart_id,cart_version),
 UNIQUE(id,customer_id)
);
CREATE INDEX order_requests_own_history ON order_requests(customer_id,created_at DESC,id DESC);

CREATE TABLE order_request_lines (
 request_id UUID PRIMARY KEY REFERENCES order_requests(id) ON DELETE RESTRICT,
 product_id UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
 variant_id UUID NOT NULL REFERENCES product_variants(id) ON DELETE RESTRICT,
 product_name TEXT NOT NULL CHECK(length(product_name) BETWEEN 1 AND 160),
 variant_name TEXT NOT NULL CHECK(length(variant_name) BETWEEN 1 AND 120),
 quantity INTEGER NOT NULL CHECK(quantity=1),
 unit_price_vnd BIGINT NOT NULL CHECK(unit_price_vnd>=0),
 snapshot JSONB NOT NULL CHECK(jsonb_typeof(snapshot)='object'),
 CHECK((snapshot->>'quantity') IS NOT DISTINCT FROM '1'),
 CHECK((snapshot#>>'{pricing,type}') IS NOT DISTINCT FROM 'MADE_TO_ORDER_DRINK'),
 CHECK((snapshot#>>'{pricing,productId}') IS NOT DISTINCT FROM product_id::text),
 CHECK((snapshot#>>'{pricing,variantId}') IS NOT DISTINCT FROM variant_id::text),
 CHECK((snapshot#>>'{selection,variantId}') IS NOT DISTINCT FROM variant_id::text),
 CHECK((snapshot#>>'{pricing,productName}') IS NOT DISTINCT FROM product_name),
 CHECK((snapshot#>>'{pricing,variantName}') IS NOT DISTINCT FROM variant_name),
 CHECK((snapshot#>>'{pricing,unitPriceVnd}') IS NOT DISTINCT FROM unit_price_vnd::text)
);

CREATE TABLE order_request_receipts (
 customer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 key_hash TEXT NOT NULL CHECK(key_hash ~ '^[a-f0-9]{64}$'),
 request_hash TEXT NOT NULL CHECK(request_hash ~ '^[a-f0-9]{64}$'),
 request_id UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(customer_id,key_hash),
 FOREIGN KEY(request_id,customer_id) REFERENCES order_requests(id,customer_id) ON DELETE RESTRICT
);

CREATE FUNCTION order_request_header_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Request history cannot be removed' USING ERRCODE='23514'; END IF;
 IF ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.store_scope,NEW.cart_id,NEW.cart_version,
        NEW.total_vnd,NEW.currency,NEW.fulfillment,NEW.cart_captured_at,NEW.created_at)
    IS DISTINCT FROM
    ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.store_scope,OLD.cart_id,OLD.cart_version,
        OLD.total_vnd,OLD.currency,OLD.fulfillment,OLD.cart_captured_at,OLD.created_at)
    OR OLD.state<>'UNADMITTED' OR NEW.state<>'CUSTOMER_CANCELLED' OR NEW.version<>OLD.version+1 THEN
  RAISE EXCEPTION 'Only customer cancellation of an unadmitted request is allowed' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER order_request_header_guard BEFORE UPDATE OR DELETE ON order_requests
 FOR EACH ROW EXECUTE FUNCTION order_request_header_guard();

CREATE FUNCTION order_request_immutable() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 RAISE EXCEPTION 'Request snapshots and receipts are immutable' USING ERRCODE='23514';
END $$;
CREATE TRIGGER order_request_line_immutable BEFORE UPDATE OR DELETE ON order_request_lines
 FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER order_request_receipt_immutable BEFORE UPDATE OR DELETE ON order_request_receipts
 FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER order_request_no_truncate BEFORE TRUNCATE ON order_requests
 FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER order_request_line_no_truncate BEFORE TRUNCATE ON order_request_lines
 FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER order_request_receipt_no_truncate BEFORE TRUNCATE ON order_request_receipts
 FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();

CREATE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM order_request_lines l WHERE l.request_id=NEW.id
               AND l.quantity=1 AND l.unit_price_vnd=NEW.total_vnd)
    OR NOT EXISTS(SELECT 1 FROM order_request_receipts r WHERE r.request_id=NEW.id AND r.customer_id=NEW.customer_id)
    OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='ORDER_REQUEST'
                  AND a.resource_ref=NEW.id::text AND a.actor_ref=NEW.customer_id::text
                  AND a.outcome='SUCCESS' AND a.action=CASE NEW.state
                    WHEN 'UNADMITTED' THEN 'ORDER_REQUEST_SUBMITTED' ELSE 'ORDER_REQUEST_CUSTOMER_CANCELLED' END) THEN
  RAISE EXCEPTION 'Request snapshot, receipt and audit must commit together' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER order_request_complete AFTER INSERT OR UPDATE ON order_requests
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION order_request_complete();
