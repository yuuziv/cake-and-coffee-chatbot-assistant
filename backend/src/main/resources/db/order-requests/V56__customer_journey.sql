ALTER TABLE carts DROP CONSTRAINT carts_state_check,
 ADD CONSTRAINT carts_state_v56 CHECK(state IN ('ACTIVE','MERGED','EXPIRED','SUBMITTED')),
 ADD CONSTRAINT submitted_cart_customer_v56 CHECK(state<>'SUBMITTED' OR user_id IS NOT NULL);

ALTER TABLE customer_delivery_inquiries ADD COLUMN detached_cart boolean NOT NULL DEFAULT false,
 ADD COLUMN journey_id uuid REFERENCES customer_delivery_inquiries(id),
 ADD COLUMN supersedes_id uuid UNIQUE REFERENCES customer_delivery_inquiries(id),
 ADD CONSTRAINT delivery_replacement_v56 CHECK((journey_id IS NULL)=(supersedes_id IS NULL));

CREATE FUNCTION submitted_cart_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='carts' THEN
   IF OLD.state='SUBMITTED' THEN
     RAISE EXCEPTION 'Submitted cart is immutable' USING ERRCODE='23514';
   END IF;
 ELSE
   IF (TG_OP<>'INSERT' AND EXISTS(SELECT 1 FROM carts WHERE id=OLD.cart_id AND state='SUBMITTED'))
      OR (TG_OP<>'DELETE' AND EXISTS(SELECT 1 FROM carts WHERE id=NEW.cart_id AND state='SUBMITTED'))
   THEN RAISE EXCEPTION 'Submitted cart lines are immutable' USING ERRCODE='23514'; END IF;
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER submitted_cart_root_guard BEFORE UPDATE OR DELETE ON carts
 FOR EACH ROW EXECUTE FUNCTION submitted_cart_guard();
CREATE TRIGGER submitted_cart_line_guard BEFORE INSERT OR UPDATE OR DELETE ON cart_items
 FOR EACH ROW EXECUTE FUNCTION submitted_cart_guard();

CREATE FUNCTION delivery_cart_provenance_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF ROW(NEW.detached_cart,NEW.journey_id,NEW.supersedes_id)
       IS DISTINCT FROM ROW(OLD.detached_cart,OLD.journey_id,OLD.supersedes_id) THEN
   RAISE EXCEPTION 'Inquiry cart provenance is immutable' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER delivery_cart_provenance_guard BEFORE UPDATE ON customer_delivery_inquiries
 FOR EACH ROW EXECUTE FUNCTION delivery_cart_provenance_guard();

CREATE FUNCTION valid_delivery_fee_policy(free_m int,max_m int,step_m int,step_vnd int)
RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT free_m BETWEEN 0 AND max_m AND max_m BETWEEN 0 AND 100000
    AND step_m BETWEEN 1 AND 100000 AND step_vnd BETWEEN 0 AND 1000000
    AND ((max_m::bigint-free_m+step_m-1)/NULLIF(step_m,0))<=100
$$;

ALTER TABLE customer_store_delivery_settings
 ADD COLUMN free_m int NOT NULL DEFAULT 2000,
 ADD COLUMN max_m int NOT NULL DEFAULT 5000,
 ADD COLUMN step_m int NOT NULL DEFAULT 1000,
 ADD COLUMN step_vnd int NOT NULL DEFAULT 5000,
 ADD CONSTRAINT store_fee_parameters_v56 CHECK(valid_delivery_fee_policy(free_m,max_m,step_m,step_vnd));

ALTER TABLE customer_delivery_manual_offers
 DROP CONSTRAINT customer_delivery_manual_offers_distance_m_check,
 DROP CONSTRAINT customer_delivery_manual_offers_check,
 ADD COLUMN free_m int,
 ADD COLUMN max_m int,
 ADD COLUMN step_m int,
 ADD COLUMN step_vnd int,
 ADD CONSTRAINT manual_offer_policy_v56 CHECK(
  (num_nonnulls(free_m,max_m,step_m,step_vnd)=0 AND distance_m BETWEEN 0 AND 5000
   AND fee_vnd=CASE WHEN distance_m<=2000 THEN 0 ELSE 5000*((distance_m-2001)/1000+1) END)
  OR (num_nonnulls(free_m,max_m,step_m,step_vnd)=4 AND valid_delivery_fee_policy(free_m,max_m,step_m,step_vnd)
   AND distance_m BETWEEN 0 AND max_m
   AND fee_vnd=CASE WHEN distance_m<=free_m THEN 0
       ELSE ((distance_m::bigint-free_m+step_m-1)/NULLIF(step_m,0))*step_vnd END)
 );

CREATE FUNCTION manual_offer_policy_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 SELECT s.free_m,s.max_m,s.step_m,s.step_vnd INTO STRICT NEW.free_m,NEW.max_m,NEW.step_m,NEW.step_vnd
 FROM customer_delivery_inquiries i JOIN customer_store_delivery_settings s ON s.store_id=i.store_id
 WHERE i.id=NEW.inquiry_id AND s.version=NEW.delivery_settings_version
   AND i.delivery_settings_version=s.version AND s.fee_mode='MANUAL_DISTANCE_V1' FOR SHARE OF s;
 RETURN NEW;
EXCEPTION WHEN no_data_found THEN
 RAISE EXCEPTION 'Current settings version required for a new delivery offer' USING ERRCODE='23514';
END $$;
CREATE TRIGGER manual_offer_policy_snapshot BEFORE INSERT ON customer_delivery_manual_offers
 FOR EACH ROW EXECUTE FUNCTION manual_offer_policy_snapshot();

CREATE VIEW customer_order_journeys AS
 SELECT i.customer_id,COALESCE(i.journey_id,i.id) id,'delivery'::text kind,i.created_at,'DELIVERY'::text fulfillment,
   COALESCE(o.state,r.state,CASE
    WHEN i.expires_at<=clock_timestamp() AND i.state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED') THEN 'EXPIRED'
    WHEN i.state='QUOTED' AND f.expires_at<=clock_timestamp() THEN 'OFFER_EXPIRED'
    ELSE i.state END) state,
   COALESCE(r.total_vnd,CASE WHEN i.state='QUOTED' AND f.expires_at>clock_timestamp()
          AND i.expires_at>clock_timestamp() THEN f.total_vnd END) total_vnd,
   ARRAY(SELECT line->'pricing'->>'productName' FROM jsonb_array_elements(i.cart_snapshot) line) names
 FROM customer_delivery_inquiries i
 LEFT JOIN customer_delivery_manual_offers f ON f.id=i.current_offer_id
 LEFT JOIN order_requests r ON r.id=i.request_id LEFT JOIN mvp_orders o ON o.request_id=r.id
 WHERE NOT EXISTS(SELECT 1 FROM customer_delivery_inquiries successor WHERE successor.supersedes_id=i.id)
 UNION ALL
 SELECT r.customer_id,r.id,'request',r.created_at,r.fulfillment,COALESCE(o.state,r.state),r.total_vnd,
   ARRAY(SELECT l.product_name FROM order_request_lines l WHERE l.request_id=r.id ORDER BY l.line_no)
 FROM order_requests r LEFT JOIN mvp_orders o ON o.request_id=r.id
 WHERE NOT EXISTS(SELECT 1 FROM customer_delivery_inquiries i WHERE i.request_id=r.id);

CREATE TABLE customer_journey_notifications (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 customer_id uuid NOT NULL REFERENCES users(id),
 source text NOT NULL,
 aggregate_id uuid NOT NULL,
 version bigint NOT NULL,
 event text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 read_at timestamptz,
 UNIQUE(source,aggregate_id,version,event)
);
CREATE INDEX customer_journey_notification_feed ON customer_journey_notifications(customer_id,id DESC);
CREATE INDEX customer_journey_notification_unread ON customer_journey_notifications(customer_id) WHERE read_at IS NULL;

CREATE FUNCTION emit_customer_journey_notification() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE event_name text;
BEGIN
 IF NEW.customer_id IS NULL THEN RETURN NEW; END IF;
 IF TG_OP='UPDATE' AND NEW.state=OLD.state THEN
   IF TG_TABLE_NAME='mvp_orders' THEN
     IF NEW.paid_at IS NULL OR OLD.paid_at IS NOT NULL THEN RETURN NEW; END IF;
     event_name:='PAYMENT_CONFIRMED';
   ELSIF TG_TABLE_NAME='customer_delivery_inquiries' AND NEW.state='QUOTED' THEN
     event_name:='QUOTED';
   ELSE RETURN NEW;
   END IF;
 ELSE
   event_name:=NEW.state;
 END IF;
 IF (TG_TABLE_NAME='customer_delivery_inquiries' AND event_name='CONFIRMED')
     OR (TG_TABLE_NAME='customer_delivery_inquiries' AND event_name='CANCELLED' AND to_jsonb(NEW)->>'message'='Đã gửi lại với địa chỉ mới.')
     OR (TG_TABLE_NAME='order_requests' AND event_name='ACCEPTED_AWAITING_PAYMENT')
     OR (TG_TABLE_NAME='order_requests' AND TG_OP='INSERT' AND to_jsonb(NEW)->>'fulfillment'='DELIVERY') THEN
   RETURN NEW;
 END IF;
 INSERT INTO customer_journey_notifications(customer_id,source,aggregate_id,version,event)
 VALUES(NEW.customer_id,TG_TABLE_NAME,NEW.id,NEW.version,event_name) ON CONFLICT DO NOTHING;
 IF TG_TABLE_NAME='mvp_orders' AND TG_OP='UPDATE' AND event_name<>'PAYMENT_CONFIRMED' THEN
   IF NEW.paid_at IS NOT NULL AND OLD.paid_at IS NULL THEN
     INSERT INTO customer_journey_notifications(customer_id,source,aggregate_id,version,event)
     VALUES(NEW.customer_id,TG_TABLE_NAME,NEW.id,NEW.version,'PAYMENT_CONFIRMED') ON CONFLICT DO NOTHING;
   END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER inquiry_notifications AFTER INSERT OR UPDATE ON customer_delivery_inquiries
 FOR EACH ROW EXECUTE FUNCTION emit_customer_journey_notification();
CREATE TRIGGER request_notifications AFTER INSERT OR UPDATE ON order_requests
 FOR EACH ROW EXECUTE FUNCTION emit_customer_journey_notification();
CREATE TRIGGER order_notifications AFTER INSERT OR UPDATE ON mvp_orders
 FOR EACH ROW EXECUTE FUNCTION emit_customer_journey_notification();

CREATE TABLE delivery_address_jobs (
 inquiry_id uuid PRIMARY KEY REFERENCES customer_delivery_inquiries(id),
 state text NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','RUNNING','COMPLETE','UNAVAILABLE')),
 attempts smallint NOT NULL DEFAULT 0 CHECK(attempts BETWEEN 0 AND 3),
 next_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 token uuid,
 result jsonb,
 CHECK((state='COMPLETE')=(result IS NOT NULL))
);
CREATE INDEX delivery_address_ready_jobs ON delivery_address_jobs(next_at) WHERE state IN ('PENDING','RUNNING');
CREATE FUNCTION enqueue_delivery_address_check() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO delivery_address_jobs(inquiry_id) VALUES(NEW.id);
 RETURN NEW;
END $$;
CREATE TRIGGER enqueue_delivery_address_check AFTER INSERT ON customer_delivery_inquiries
 FOR EACH ROW EXECUTE FUNCTION enqueue_delivery_address_check();
