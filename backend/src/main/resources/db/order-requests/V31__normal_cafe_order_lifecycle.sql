-- Owner-approved limited policy: accept before cash; never prepare before real cashier confirmation.
CREATE TABLE mvp_orders (
 id UUID PRIMARY KEY,request_id UUID NOT NULL UNIQUE REFERENCES order_requests(id),
 store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id),customer_id UUID NOT NULL REFERENCES users(id),
 state TEXT NOT NULL CHECK(state IN ('WAITING_PAYMENT','READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','CANCELLED','EXPIRED')),
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),total_vnd BIGINT NOT NULL CHECK(total_vnd>=0),currency TEXT NOT NULL DEFAULT 'VND' CHECK(currency='VND'),
 product_type TEXT NOT NULL CHECK(product_type='MADE_TO_ORDER_DRINK'),recipe_version_id UUID NOT NULL REFERENCES recipe_versions(id),
 assigned_to UUID REFERENCES users(id),accepted_by UUID NOT NULL REFERENCES users(id),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),expires_at TIMESTAMPTZ NOT NULL,
 paid_at TIMESTAMPTZ,started_at TIMESTAMPTZ,ready_at TIMESTAMPTZ,completed_at TIMESTAMPTZ,
 CHECK(expires_at=created_at+INTERVAL '30 minutes'),
 CHECK(state NOT IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED') OR paid_at IS NOT NULL),
 CHECK(state NOT IN ('IN_PREPARATION','READY_FOR_PICKUP','COMPLETED') OR started_at IS NOT NULL),
 CHECK(state NOT IN ('READY_FOR_PICKUP','COMPLETED') OR ready_at IS NOT NULL),CHECK(state<>'COMPLETED' OR completed_at IS NOT NULL)
);
CREATE INDEX mvp_store_queue ON mvp_orders(store_id,state,created_at,id);
CREATE TABLE mvp_reservations (
 order_id UUID NOT NULL REFERENCES mvp_orders(id),lot_id UUID NOT NULL REFERENCES inventory_lots(id),
 ingredient_id UUID NOT NULL REFERENCES ingredients(id),quantity NUMERIC NOT NULL CHECK(quantity>0 AND scale(quantity)<=6),
 state TEXT NOT NULL CHECK(state IN ('HELD','CONSUMED','RELEASED')), PRIMARY KEY(order_id,lot_id)
);
CREATE TABLE mvp_cash_receipts (
 id UUID PRIMARY KEY,order_id UUID NOT NULL UNIQUE REFERENCES mvp_orders(id),cashier_id UUID NOT NULL REFERENCES users(id),
 amount_vnd BIGINT NOT NULL CHECK(amount_vnd>=0),currency TEXT NOT NULL CHECK(currency='VND'),kind TEXT NOT NULL CHECK(kind='CASH'),
 received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE mvp_order_events (
 id UUID PRIMARY KEY,order_id UUID NOT NULL REFERENCES mvp_orders(id),state TEXT NOT NULL,
 actor_ref TEXT NOT NULL,note TEXT NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE mvp_stock_movements ADD FOREIGN KEY(order_id) REFERENCES mvp_orders(id);
ALTER TABLE order_requests ADD COLUMN accepted_order_id UUID UNIQUE REFERENCES mvp_orders(id) DEFERRABLE INITIALLY DEFERRED,
 ADD COLUMN accepted_by UUID REFERENCES users(id),ADD COLUMN accepted_at TIMESTAMPTZ;
ALTER TABLE order_requests DROP CONSTRAINT order_request_state_v29,DROP CONSTRAINT order_request_lifecycle_v29;
ALTER TABLE order_requests ADD CONSTRAINT order_request_state_v31 CHECK(state IN ('UNADMITTED','CUSTOMER_CANCELLED','STORE_DECLINED','ACCEPTED_AWAITING_PAYMENT')),
 ADD CONSTRAINT order_request_lifecycle_v31 CHECK(
 (state='UNADMITTED' AND version=0 AND cancelled_at IS NULL AND declined_by IS NULL AND declined_at IS NULL AND decline_reason IS NULL AND accepted_order_id IS NULL AND accepted_by IS NULL AND accepted_at IS NULL)
 OR (state='CUSTOMER_CANCELLED' AND version=1 AND cancelled_at IS NOT NULL AND isfinite(cancelled_at) AND cancelled_at>=created_at AND declined_by IS NULL AND declined_at IS NULL AND decline_reason IS NULL AND accepted_order_id IS NULL AND accepted_by IS NULL AND accepted_at IS NULL)
 OR (state='STORE_DECLINED' AND version=1 AND cancelled_at IS NULL AND declined_by IS NOT NULL AND declined_at IS NOT NULL AND isfinite(declined_at) AND declined_at>=created_at AND decline_reason IS NOT NULL AND length(decline_reason) BETWEEN 3 AND 240 AND decline_reason=btrim(decline_reason) AND decline_reason !~ '[[:cntrl:]]' AND accepted_order_id IS NULL AND accepted_by IS NULL AND accepted_at IS NULL)
 OR (state='ACCEPTED_AWAITING_PAYMENT' AND version=1 AND cancelled_at IS NULL AND declined_by IS NULL AND declined_at IS NULL AND decline_reason IS NULL AND accepted_order_id IS NOT NULL AND accepted_by IS NOT NULL AND accepted_at IS NOT NULL AND accepted_at>=created_at)
 );
CREATE OR REPLACE FUNCTION order_request_header_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.store_scope,NEW.cart_id,NEW.cart_version,NEW.total_vnd,NEW.currency,NEW.fulfillment,NEW.cart_captured_at,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.store_scope,OLD.cart_id,OLD.cart_version,OLD.total_vnd,OLD.currency,OLD.fulfillment,OLD.cart_captured_at,OLD.created_at)
 OR OLD.state<>'UNADMITTED' OR NEW.state NOT IN ('CUSTOMER_CANCELLED','STORE_DECLINED','ACCEPTED_AWAITING_PAYMENT') OR NEW.version<>OLD.version+1 THEN
  RAISE EXCEPTION 'Only an explicit terminal intake decision is allowed' USING ERRCODE='23514'; END IF;RETURN NEW;
END $$;
CREATE FUNCTION mvp_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.request_id,NEW.store_id,NEW.customer_id,NEW.total_vnd,NEW.currency,NEW.product_type,NEW.recipe_version_id,NEW.accepted_by,NEW.created_at,NEW.expires_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.request_id,OLD.store_id,OLD.customer_id,OLD.total_vnd,OLD.currency,OLD.product_type,OLD.recipe_version_id,OLD.accepted_by,OLD.created_at,OLD.expires_at)
 OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Immutable order identity/version' USING ERRCODE='23514'; END IF;
 IF NOT ((OLD.state='WAITING_PAYMENT' AND NEW.state IN ('READY_TO_PREPARE','CANCELLED','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state IN ('IN_PREPARATION','EXPIRED'))
 OR (OLD.state='IN_PREPARATION' AND NEW.state='READY_FOR_PICKUP')
 OR (OLD.state='READY_FOR_PICKUP' AND NEW.state='COMPLETED')
 OR (OLD.state IN ('READY_TO_PREPARE','IN_PREPARATION') AND NEW.state=OLD.state AND NEW.assigned_to IS DISTINCT FROM OLD.assigned_to)) THEN
 RAISE EXCEPTION 'Invalid operational state transition' USING ERRCODE='23514';END IF;
 IF ROW(NEW.paid_at,NEW.started_at,NEW.ready_at,NEW.completed_at) IS DISTINCT FROM ROW(OLD.paid_at,OLD.started_at,OLD.ready_at,OLD.completed_at)
 AND NOT ((OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL AND NEW.state='READY_TO_PREPARE' AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.started_at IS NULL AND NEW.started_at IS NOT NULL AND NEW.state='IN_PREPARATION' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.ready_at IS NULL AND NEW.ready_at IS NOT NULL AND NEW.state='READY_FOR_PICKUP' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.completed_at IS NULL AND NEW.completed_at IS NOT NULL AND NEW.state='COMPLETED' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at)) THEN RAISE EXCEPTION 'Operational timestamps immutable' USING ERRCODE='23514';END IF;
 RETURN NEW;END $$;
CREATE TRIGGER mvp_order_guard BEFORE UPDATE OR DELETE ON mvp_orders FOR EACH ROW EXECUTE FUNCTION mvp_order_guard();
CREATE FUNCTION mvp_reservation_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.order_id,NEW.lot_id,NEW.ingredient_id,NEW.quantity) IS DISTINCT FROM ROW(OLD.order_id,OLD.lot_id,OLD.ingredient_id,OLD.quantity)
 OR OLD.state<>'HELD' OR NEW.state NOT IN ('CONSUMED','RELEASED') THEN RAISE EXCEPTION 'Invalid reservation transition' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER mvp_reservation_guard BEFORE UPDATE OR DELETE ON mvp_reservations FOR EACH ROW EXECUTE FUNCTION mvp_reservation_guard();
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['mvp_cash_receipts','mvp_order_events'] LOOP
 EXECUTE format('CREATE TRIGGER mvp_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION inventory_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['mvp_cash_receipts','mvp_order_events','mvp_orders','mvp_reservations'] LOOP
 EXECUTE format('CREATE TRIGGER mvp_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable()',t);
 END LOOP;END $$;
CREATE FUNCTION mvp_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 IF TG_TABLE_NAME='mvp_orders' THEN o=NEW; ELSE SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id; END IF;
 IF NOT EXISTS(SELECT 1 FROM order_requests r WHERE r.id=o.request_id AND r.accepted_order_id=o.id AND r.customer_id=o.customer_id AND r.store_id=o.store_id AND r.total_vnd=o.total_vnd)
 OR NOT EXISTS(SELECT 1 FROM mvp_order_events e WHERE e.order_id=o.id AND e.state=o.state)
 OR NOT EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id)
 OR (o.paid_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd AND p.kind='CASH' AND p.currency='VND'))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_order_complete AFTER INSERT OR UPDATE ON mvp_orders DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_order_complete();
CREATE CONSTRAINT TRIGGER mvp_receipt_complete AFTER INSERT ON mvp_cash_receipts DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_order_complete();

CREATE OR REPLACE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM order_request_lines l WHERE l.request_id=NEW.id AND l.quantity=1 AND l.unit_price_vnd=NEW.total_vnd)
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
