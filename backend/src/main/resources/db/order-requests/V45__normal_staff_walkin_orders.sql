-- Staff-assisted walk-in orders reuse the normal request/admission/cash/production lifecycle.
-- No store, role, authority, stock, payment or demo data is created.
ALTER TABLE order_requests ADD COLUMN intake_source TEXT NOT NULL DEFAULT 'CUSTOMER' CHECK(intake_source IN('CUSTOMER','WALK_IN'));
ALTER TABLE order_requests ALTER COLUMN customer_id DROP NOT NULL, ALTER COLUMN cart_id DROP NOT NULL, ALTER COLUMN cart_version DROP NOT NULL, ALTER COLUMN cart_captured_at DROP NOT NULL;
ALTER TABLE order_requests ADD CONSTRAINT request_source_identity CHECK(
 (intake_source='CUSTOMER' AND customer_id IS NOT NULL AND cart_id IS NOT NULL AND cart_version IS NOT NULL AND cart_captured_at IS NOT NULL)
 OR (intake_source='WALK_IN' AND customer_id IS NULL AND cart_id IS NULL AND cart_version IS NULL AND cart_captured_at IS NULL AND fulfillment='PICKUP' AND quote_id IS NULL AND delivery_fee_vnd=0));
ALTER TABLE mvp_orders ALTER COLUMN customer_id DROP NOT NULL;
CREATE TABLE pos_quotes (
 id UUID PRIMARY KEY, actor_id UUID NOT NULL REFERENCES users(id),store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),
 lines JSONB NOT NULL CHECK(jsonb_typeof(lines)='array'),total_vnd BIGINT NOT NULL CHECK(total_vnd>=0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),expires_at TIMESTAMPTZ NOT NULL DEFAULT(clock_timestamp()+interval '3 minutes')
);
CREATE TABLE pos_request_entries (
 request_id UUID PRIMARY KEY REFERENCES order_requests(id),quote_id UUID NOT NULL UNIQUE REFERENCES pos_quotes(id),
 actor_id UUID NOT NULL REFERENCES users(id),store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),
 key_hash TEXT NOT NULL CHECK(key_hash ~ '^[a-f0-9]{64}$'),payload_hash TEXT NOT NULL CHECK(payload_hash ~ '^[a-f0-9]{64}$'),
 guest_name TEXT NOT NULL CHECK(length(guest_name)<=70),service_mode TEXT NOT NULL CHECK(service_mode IN('DINE_IN','TAKEAWAY')),
 table_label TEXT NOT NULL CHECK(length(table_label)<=12),note TEXT NOT NULL CHECK(length(note)<=240),
 UNIQUE(actor_id,key_hash)
);
CREATE TRIGGER pos_quote_immutable BEFORE UPDATE OR DELETE ON pos_quotes FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER pos_request_immutable BEFORE UPDATE OR DELETE ON pos_request_entries FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE FUNCTION pos_source_immutable() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.intake_source IS DISTINCT FROM OLD.intake_source THEN RAISE EXCEPTION 'Request origin immutable' USING ERRCODE='23514'; END IF; RETURN NEW; END $$;
CREATE TRIGGER pos_source_immutable BEFORE UPDATE ON order_requests FOR EACH ROW EXECUTE FUNCTION pos_source_immutable();
CREATE FUNCTION pos_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.intake_source='WALK_IN' AND NOT EXISTS(
 SELECT 1 FROM order_requests r JOIN pos_request_entries p ON p.request_id=r.id JOIN pos_quotes q ON q.id=p.quote_id
 JOIN order_request_staff_memberships m ON m.user_id=p.actor_id AND m.store_id=p.store_id JOIN users u ON u.id=m.user_id
 WHERE r.id=NEW.id AND r.state='ACCEPTED_AWAITING_PAYMENT' AND r.accepted_by=p.actor_id AND r.store_id=p.store_id
 AND q.actor_id=p.actor_id AND q.store_id=p.store_id AND q.total_vnd=r.total_vnd AND q.created_at<=r.created_at AND r.created_at<=q.expires_at
 AND q.lines=(SELECT jsonb_agg(l.snapshot ORDER BY l.line_no) FROM order_request_lines l WHERE l.request_id=r.id)
 AND u.status='ACTIVE' AND m.active AND m.can_accept AND store_job_permission(m.user_id,'ORDER_CONFIRM') AND store_job_permission(m.user_id,'ORDER_STORE_READ')
 AND NOT store_has_owner_binding(m.user_id,m.store_id)) THEN RAISE EXCEPTION 'Walk-in requires current non-Owner Sales authority and complete admission' USING ERRCODE='23514'; END IF; RETURN NEW; END $$;
CREATE CONSTRAINT TRIGGER pos_request_complete AFTER INSERT OR UPDATE ON order_requests DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION pos_request_complete();
CREATE OR REPLACE FUNCTION order_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (SELECT count(*) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.line_count OR (SELECT coalesce(sum(quantity::numeric*unit_price_vnd),0) FROM order_request_lines WHERE request_id=NEW.id)<>NEW.subtotal_vnd
 OR (NEW.intake_source='CUSTOMER' AND NOT EXISTS(SELECT 1 FROM order_request_receipts r WHERE r.request_id=NEW.id AND r.customer_id=NEW.customer_id)) OR (NEW.intake_source='WALK_IN' AND NOT EXISTS(SELECT 1 FROM pos_request_entries p WHERE p.request_id=NEW.id AND p.store_id=NEW.store_id))
 OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='ORDER_REQUEST' AND a.resource_ref=NEW.id::text
  AND a.actor_ref=CASE WHEN NEW.state='STORE_DECLINED' THEN NEW.declined_by::text WHEN NEW.state='ACCEPTED_AWAITING_PAYMENT' THEN NEW.accepted_by::text ELSE coalesce(NEW.customer_id::text,(SELECT actor_id::text FROM pos_request_entries WHERE request_id=NEW.id)) END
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
 IF NEW.state='ACCEPTED_AWAITING_PAYMENT' AND NOT EXISTS(SELECT 1 FROM mvp_orders o WHERE o.id=NEW.accepted_order_id AND o.request_id=NEW.id AND o.store_id=NEW.store_id AND o.customer_id IS NOT DISTINCT FROM NEW.customer_id) THEN RAISE EXCEPTION 'Accepted request requires its order' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION mvp_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 IF TG_TABLE_NAME='mvp_orders' THEN o=NEW; ELSE SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id; END IF;
 IF NOT EXISTS(SELECT 1 FROM order_requests r WHERE r.id=o.request_id AND r.accepted_order_id=o.id AND r.customer_id IS NOT DISTINCT FROM o.customer_id AND r.store_id=o.store_id AND r.total_vnd=o.total_vnd)
 OR NOT EXISTS(SELECT 1 FROM mvp_order_events e WHERE e.order_id=o.id AND e.state=o.state)
 OR NOT EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id)
 OR EXISTS(SELECT 1 FROM mvp_order_work w JOIN order_request_lines l ON l.request_id=w.request_id AND l.line_no=w.line_no WHERE w.order_id=o.id AND (w.request_id<>o.request_id OR w.quantity<>l.quantity OR w.recipe_version_id<>(l.snapshot#>>'{pricing,recipeVersionId}')::uuid))
 OR (SELECT count(*) FROM mvp_order_work w WHERE w.order_id=o.id)<>(SELECT line_count FROM order_requests WHERE id=o.request_id)
 OR (o.ready_at IS NOT NULL AND EXISTS(SELECT 1 FROM mvp_order_work w WHERE w.order_id=o.id AND NOT w.completed))
 OR EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND (p.amount_vnd<>o.total_vnd OR o.paid_at IS NULL))
 OR (o.paid_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd AND p.kind=CASE WHEN o.fulfillment='DELIVERY' THEN 'COD' ELSE 'CASH' END AND p.currency='VND'))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;

CREATE TRIGGER pos_quote_no_truncate BEFORE TRUNCATE ON pos_quotes FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER pos_request_no_truncate BEFORE TRUNCATE ON pos_request_entries FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
