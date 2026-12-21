-- Explicit scoped negative decision only. Existing memberships get NO decision grant.
ALTER TABLE order_request_staff_memberships ADD COLUMN can_decline BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE order_requests ADD COLUMN declined_by UUID REFERENCES users(id) ON DELETE RESTRICT,
 ADD COLUMN declined_at TIMESTAMPTZ, ADD COLUMN decline_reason TEXT;
DO $$ DECLARE c RECORD; n INTEGER=0; BEGIN
 FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='order_requests'::regclass AND contype='c'
          AND pg_get_constraintdef(oid) LIKE '%UNADMITTED%' LOOP
  EXECUTE format('ALTER TABLE order_requests DROP CONSTRAINT %I',c.conname); n=n+1;
 END LOOP;
 IF n<>2 THEN RAISE EXCEPTION 'Unexpected request state constraints'; END IF;
END $$;
ALTER TABLE order_requests ADD CONSTRAINT order_request_state_v29 CHECK(state IN ('UNADMITTED','CUSTOMER_CANCELLED','STORE_DECLINED')),
 ADD CONSTRAINT order_request_lifecycle_v29 CHECK(
 (state='UNADMITTED' AND version=0 AND cancelled_at IS NULL AND declined_by IS NULL AND declined_at IS NULL AND decline_reason IS NULL)
 OR (state='CUSTOMER_CANCELLED' AND version=1 AND cancelled_at IS NOT NULL AND isfinite(cancelled_at) AND cancelled_at>=created_at
     AND declined_by IS NULL AND declined_at IS NULL AND decline_reason IS NULL)
 OR (state='STORE_DECLINED' AND version=1 AND cancelled_at IS NULL AND declined_by IS NOT NULL AND declined_at IS NOT NULL
     AND isfinite(declined_at) AND declined_at>=created_at AND decline_reason IS NOT NULL
     AND length(decline_reason) BETWEEN 3 AND 240 AND decline_reason=btrim(decline_reason) AND decline_reason !~ '[[:cntrl:]]'));
CREATE OR REPLACE FUNCTION order_request_header_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Request history cannot be removed' USING ERRCODE='23514'; END IF;
 IF ROW(NEW.id,NEW.customer_id,NEW.store_id,NEW.store_scope,NEW.cart_id,NEW.cart_version,NEW.total_vnd,NEW.currency,NEW.fulfillment,NEW.cart_captured_at,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.customer_id,OLD.store_id,OLD.store_scope,OLD.cart_id,OLD.cart_version,OLD.total_vnd,OLD.currency,OLD.fulfillment,OLD.cart_captured_at,OLD.created_at)
 OR OLD.state<>'UNADMITTED' OR NEW.state NOT IN ('CUSTOMER_CANCELLED','STORE_DECLINED') OR NEW.version<>OLD.version+1 THEN
  RAISE EXCEPTION 'Only cancellation or negative store decision is allowed' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM order_request_lines l WHERE l.request_id=NEW.id AND l.quantity=1 AND l.unit_price_vnd=NEW.total_vnd)
 OR NOT EXISTS(SELECT 1 FROM order_request_receipts r WHERE r.request_id=NEW.id AND r.customer_id=NEW.customer_id)
 OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='ORDER_REQUEST' AND a.resource_ref=NEW.id::text
  AND a.actor_ref=CASE WHEN NEW.state='STORE_DECLINED' THEN NEW.declined_by::text ELSE NEW.customer_id::text END
  AND a.outcome='SUCCESS' AND a.action=CASE NEW.state WHEN 'UNADMITTED' THEN 'ORDER_REQUEST_SUBMITTED'
    WHEN 'CUSTOMER_CANCELLED' THEN 'ORDER_REQUEST_CUSTOMER_CANCELLED' ELSE 'ORDER_REQUEST_STORE_DECLINED' END
  AND (NEW.state<>'STORE_DECLINED' OR a.reason=NEW.decline_reason)) THEN
  RAISE EXCEPTION 'Request snapshot, receipt and audit must commit together' USING ERRCODE='23514';
 END IF;
 IF NEW.state='STORE_DECLINED' AND NOT EXISTS(SELECT 1 FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id
  WHERE m.user_id=NEW.declined_by AND m.store_id=NEW.store_id AND m.active AND m.can_decline AND u.status='ACTIVE'
  AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id
             WHERE ur.user_id=m.user_id AND p.code='ORDER_STORE_READ')) THEN
  RAISE EXCEPTION 'Current scoped decline authority required' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
