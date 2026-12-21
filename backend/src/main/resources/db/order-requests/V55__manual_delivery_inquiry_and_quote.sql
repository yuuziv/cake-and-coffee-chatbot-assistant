ALTER TABLE customer_store_delivery_settings DROP CONSTRAINT customer_store_delivery_settings_fee_mode_check,
 ADD CONSTRAINT store_fee_mode_v55 CHECK(fee_mode IN ('ZONE_FIXED_V1','ROAD_DISTANCE_V1','MANUAL_DISTANCE_V1'));
ALTER TABLE customer_store_delivery_settings DROP CONSTRAINT store_delivery_enabled_shape_v54,
 ADD CONSTRAINT store_delivery_enabled_shape_v55 CHECK (
 NOT delivery_enabled OR ((cod_enabled OR vnpay_delivery_enabled)
 AND (fee_mode IN ('ZONE_FIXED_V1','MANUAL_DISTANCE_V1') OR location_confirmed_at IS NOT NULL OR google_confirmed_at IS NOT NULL))
 );

CREATE TABLE customer_delivery_inquiries (
 id uuid PRIMARY KEY, customer_id uuid NOT NULL REFERENCES users(id),
 store_id uuid NOT NULL REFERENCES order_request_single_store(store_id),
 cart_id uuid NOT NULL REFERENCES carts(id), cart_version bigint NOT NULL CHECK(cart_version>=0),
 address_id uuid NOT NULL REFERENCES customer_addresses(id), address_version bigint NOT NULL CHECK(address_version>=0),
 address_snapshot jsonb NOT NULL CHECK(jsonb_typeof(address_snapshot)='object'),
 cart_snapshot jsonb NOT NULL CHECK(jsonb_typeof(cart_snapshot)='array'),
 subtotal_vnd bigint NOT NULL CHECK(subtotal_vnd>=0),
 payment_method text NOT NULL CHECK(payment_method IN ('CASH_ON_DELIVERY','VNPAY_SANDBOX')),
 delivery_settings_version bigint NOT NULL CHECK(delivery_settings_version>0),
 state text NOT NULL DEFAULT 'AWAITING_QUOTE' CHECK(state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED','CONFIRMED','DECLINED','CANCELLED','EXPIRED')),
 version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
 message text CHECK(length(message) BETWEEN 3 AND 240),
 current_offer_id uuid,
 request_id uuid UNIQUE REFERENCES order_requests(id),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 expires_at timestamptz NOT NULL DEFAULT clock_timestamp()+interval '30 minutes',
 CHECK((state='CONFIRMED')=(request_id IS NOT NULL)),
 CHECK(state NOT IN ('QUOTED','CONFIRMED') OR current_offer_id IS NOT NULL)
);
CREATE UNIQUE INDEX customer_active_delivery_inquiry ON customer_delivery_inquiries(customer_id,store_id,cart_id,cart_version)
 WHERE state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED');
CREATE INDEX store_delivery_inquiry_queue ON customer_delivery_inquiries(store_id,created_at DESC,id);
CREATE INDEX customer_delivery_inquiry_history ON customer_delivery_inquiries(customer_id,created_at DESC,id);

CREATE TABLE customer_delivery_manual_offers (
 id uuid PRIMARY KEY, inquiry_id uuid NOT NULL REFERENCES customer_delivery_inquiries(id),
 revision bigint NOT NULL CHECK(revision>0),
 distance_m integer NOT NULL CHECK(distance_m BETWEEN 0 AND 5000),
 fee_vnd bigint NOT NULL CHECK(fee_vnd=CASE WHEN distance_m<=2000 THEN 0 ELSE 5000*((distance_m-2001)/1000+1) END),
 subtotal_vnd bigint NOT NULL CHECK(subtotal_vnd>=0),
 total_vnd bigint NOT NULL CHECK(total_vnd=subtotal_vnd+fee_vnd),
 source text NOT NULL DEFAULT 'STAFF_MAP_REVIEW' CHECK(source='STAFF_MAP_REVIEW'),
 policy_version text NOT NULL DEFAULT 'MANUAL_DISTANCE_V1' CHECK(policy_version='MANUAL_DISTANCE_V1'),
 actor_id uuid NOT NULL REFERENCES users(id),
 reason text NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),
 delivery_settings_version bigint NOT NULL CHECK(delivery_settings_version>0),
 checked_at timestamptz NOT NULL DEFAULT clock_timestamp(), expires_at timestamptz NOT NULL,
 UNIQUE(inquiry_id,revision), UNIQUE(inquiry_id,id)
);
ALTER TABLE customer_delivery_inquiries ADD FOREIGN KEY(id,current_offer_id)
 REFERENCES customer_delivery_manual_offers(inquiry_id,id);
CREATE TRIGGER immutable_manual_offer BEFORE UPDATE OR DELETE ON customer_delivery_manual_offers
 FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TABLE customer_delivery_inquiry_receipts (
 actor_id uuid NOT NULL REFERENCES users(id), key_hash text NOT NULL, request_hash text NOT NULL,
 inquiry_id uuid NOT NULL REFERENCES customer_delivery_inquiries(id),
 PRIMARY KEY(actor_id,key_hash)
);
CREATE TRIGGER immutable_inquiry_receipt BEFORE UPDATE OR DELETE ON customer_delivery_inquiry_receipts
 FOR EACH ROW EXECUTE FUNCTION order_request_immutable();

ALTER TABLE customer_checkout_quotes ADD COLUMN manual_offer_id uuid UNIQUE REFERENCES customer_delivery_manual_offers(id);
DO $$
DECLARE historical text;
BEGIN
 SELECT pg_get_expr(conbin,conrelid) INTO STRICT historical FROM pg_constraint
 WHERE conrelid='customer_checkout_quotes'::regclass AND conname='checkout_fulfillment_shape_v54';
 ALTER TABLE customer_checkout_quotes DROP CONSTRAINT checkout_fulfillment_shape_v54;
 EXECUTE format($check$
 ALTER TABLE customer_checkout_quotes ADD CONSTRAINT checkout_fulfillment_shape_v55 CHECK (
  (manual_offer_id IS NULL AND (%s))
  OR (manual_offer_id IS NOT NULL AND fulfillment='DELIVERY'
      AND num_nonnulls(address_id,address_version,address_snapshot,delivery_settings_version)=4
      AND num_nonnulls(zone_id,zone_version,road_evidence,road_pricing_provider,road_pricing_revision,road_pricing_policy)=0)
 )$check$,historical);
END $$;

CREATE FUNCTION manual_checkout_quote_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.manual_offer_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM customer_delivery_manual_offers o JOIN customer_delivery_inquiries i ON i.id=o.inquiry_id
  JOIN order_requests r ON r.id=i.request_id AND r.quote_id=NEW.id
  WHERE o.id=NEW.manual_offer_id AND i.state='CONFIRMED' AND i.current_offer_id=o.id
    AND ROW(i.customer_id,i.store_id,i.cart_id,i.cart_version,i.address_id,i.address_version,i.address_snapshot,
            o.delivery_settings_version,o.subtotal_vnd,o.fee_vnd,o.total_vnd,NULLIF(i.payment_method,'CASH_ON_DELIVERY'))
      IS NOT DISTINCT FROM ROW(NEW.customer_id,NEW.store_id,NEW.cart_id,NEW.cart_version,NEW.address_id,NEW.address_version,
        NEW.address_snapshot,NEW.delivery_settings_version,NEW.subtotal_vnd,NEW.fee_vnd,NEW.total_vnd,NEW.payment_method)
 ) THEN RAISE EXCEPTION 'Manual delivery quote requires the confirmed offer and matching request' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER manual_checkout_quote_complete AFTER INSERT ON customer_checkout_quotes
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION manual_checkout_quote_evidence();

CREATE FUNCTION guard_delivery_inquiry_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.cart_id,NEW.cart_version,NEW.address_id,NEW.address_version,
        NEW.address_snapshot,NEW.cart_snapshot,NEW.subtotal_vnd,NEW.payment_method,NEW.delivery_settings_version,
        NEW.created_at,NEW.expires_at)
    IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.cart_id,OLD.cart_version,OLD.address_id,OLD.address_version,
        OLD.address_snapshot,OLD.cart_snapshot,OLD.subtotal_vnd,OLD.payment_method,OLD.delivery_settings_version,
        OLD.created_at,OLD.expires_at)
    OR OLD.state IN ('CONFIRMED','DECLINED','CANCELLED','EXPIRED')
    OR NEW.version <> OLD.version+1
    OR (NEW.current_offer_id IS DISTINCT FROM OLD.current_offer_id AND NEW.state<>'QUOTED')
 THEN RAISE EXCEPTION 'Delivery inquiry snapshot or terminal state is immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER immutable_delivery_inquiry_snapshot BEFORE UPDATE ON customer_delivery_inquiries
 FOR EACH ROW EXECUTE FUNCTION guard_delivery_inquiry_snapshot();
CREATE TRIGGER immutable_delivery_inquiry_history BEFORE DELETE ON customer_delivery_inquiries
 FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
