-- Preserve historical labels and IDs. Existing normalized duplicates fail migration explicitly.
ALTER TABLE cafe_tables ADD COLUMN display_name text NOT NULL DEFAULT '' CHECK (length(display_name)<=80),
 ADD COLUMN zone text NOT NULL DEFAULT '' CHECK (length(zone)<=80),
 ADD COLUMN sort_order integer NOT NULL DEFAULT 0 CHECK (sort_order>=0);
CREATE UNIQUE INDEX cafe_table_normalized_code ON cafe_tables(store_id,upper(btrim(label)));

CREATE TABLE table_service_reservations (
 id uuid PRIMARY KEY,
 store_id uuid NOT NULL,
 table_id uuid NOT NULL,
 party_size integer NOT NULL CHECK (party_size BETWEEN 1 AND 24),
 starts_at timestamptz NOT NULL,
 ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
 note text NOT NULL CHECK (length(note)<=240),
 created_by uuid NOT NULL REFERENCES users(id),
 state text NOT NULL CHECK (state IN ('CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','NO_SHOW')),
 version bigint NOT NULL DEFAULT 0,
 FOREIGN KEY (store_id,table_id) REFERENCES cafe_tables(store_id,id)
);
CREATE INDEX table_service_reservation_schedule ON table_service_reservations(store_id,table_id,starts_at)
 WHERE state IN ('CONFIRMED','CHECKED_IN');

CREATE TABLE table_service_sessions (
 id uuid PRIMARY KEY,
 store_id uuid NOT NULL,
 table_id uuid NOT NULL,
 reservation_id uuid UNIQUE REFERENCES table_service_reservations(id),
 legacy_booking_id uuid UNIQUE REFERENCES table_bookings(id),
 guest_count integer NOT NULL CHECK (guest_count BETWEEN 1 AND 24),
 opened_by uuid NOT NULL REFERENCES users(id),
 opened_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 closed_at timestamptz,
 state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN','PAYMENT_PENDING','PAID','CLOSED','CANCELLED')),
 note text NOT NULL CHECK (length(note)<=240),
 draft_quote_id uuid REFERENCES pos_quotes(id),
 draft_note text NOT NULL DEFAULT '' CHECK (length(draft_note)<=240),
 version bigint NOT NULL DEFAULT 0,
 UNIQUE (store_id,id),
 FOREIGN KEY (store_id,table_id) REFERENCES cafe_tables(store_id,id),
 CHECK (reservation_id IS NULL OR legacy_booking_id IS NULL),
 CHECK ((closed_at IS NOT NULL)=(state IN ('CLOSED','CANCELLED'))),
 CHECK (draft_quote_id IS NULL OR state='OPEN')
);
CREATE UNIQUE INDEX table_service_one_active ON table_service_sessions(store_id,table_id) WHERE closed_at IS NULL;
CREATE TABLE table_service_bills (
 id uuid PRIMARY KEY,
 session_id uuid NOT NULL REFERENCES table_service_sessions(id),
 total_vnd bigint NOT NULL CHECK (total_vnd>=0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 voided_at timestamptz,
 paid_at timestamptz,
 CHECK (voided_at IS NULL OR paid_at IS NULL)
);
CREATE UNIQUE INDEX table_service_active_bill ON table_service_bills(session_id) WHERE voided_at IS NULL;
CREATE TRIGGER table_service_bill_no_delete BEFORE DELETE ON table_service_bills FOR EACH ROW EXECUTE FUNCTION inventory_immutable();

ALTER TABLE pos_quotes ADD COLUMN table_session_id uuid,
 ADD FOREIGN KEY (store_id,table_session_id) REFERENCES table_service_sessions(store_id,id);

ALTER TABLE pos_request_entries ADD COLUMN table_session_id uuid,
 ADD FOREIGN KEY (store_id,table_session_id) REFERENCES table_service_sessions(store_id,id),
 ADD CHECK (table_session_id IS NULL OR service_mode='DINE_IN');
ALTER TABLE mvp_orders ADD COLUMN table_session_id uuid,
 ADD FOREIGN KEY (store_id,table_session_id) REFERENCES table_service_sessions(store_id,id),
 ADD CHECK (table_session_id IS NULL OR (fulfillment='PICKUP' AND NOT cod_authorized
   AND customer_id IS NULL AND intended_payment_method='CASH_AT_COUNTER'
   AND state IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','CANCELLED','EXPIRED')
   AND (paid_at IS NULL OR state='COMPLETED')));
CREATE INDEX mvp_orders_table_session ON mvp_orders(table_session_id) WHERE table_session_id IS NOT NULL;
-- These V37 checks encode the payment and completed-order gates.
ALTER TABLE mvp_orders DROP CONSTRAINT mvp_orders_check2, DROP CONSTRAINT mvp_orders_check5;
ALTER TABLE mvp_orders ADD CONSTRAINT table_service_prep_payment CHECK (
 state NOT IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID')
 OR paid_at IS NOT NULL OR (fulfillment='DELIVERY' AND cod_authorized) OR table_session_id IS NOT NULL),
 ADD CONSTRAINT table_service_completed_payment CHECK (
 state<>'COMPLETED' OR (fulfillment='PICKUP' AND completed_at IS NOT NULL AND (paid_at IS NOT NULL OR table_session_id IS NOT NULL)));

ALTER TABLE mvp_cash_receipts ALTER COLUMN order_id DROP NOT NULL,
 ADD COLUMN table_bill_id uuid UNIQUE REFERENCES table_service_bills(id),
 ADD CHECK ((order_id IS NOT NULL AND table_bill_id IS NULL) OR (order_id IS NULL AND table_bill_id IS NOT NULL AND kind='CASH'));

CREATE VIEW mvp_cash_order_allocations AS
 SELECT id,order_id,cashier_id,amount_vnd,currency,kind,received_at FROM mvp_cash_receipts WHERE order_id IS NOT NULL
 UNION ALL
 SELECT p.id,o.id,p.cashier_id,o.total_vnd,p.currency,p.kind,p.received_at
 FROM mvp_cash_receipts p JOIN table_service_bills b ON b.id=p.table_bill_id
 JOIN mvp_orders o ON o.table_session_id=b.session_id AND o.state='COMPLETED' AND o.paid_at=b.paid_at;

CREATE OR REPLACE FUNCTION mvp_cash_audit_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.table_bill_id IS NOT NULL THEN RETURN NEW; END IF;
 IF NOT EXISTS(SELECT 1 FROM mvp_orders o JOIN order_request_staff_memberships m ON m.store_id=o.store_id AND m.user_id=NEW.cashier_id
   JOIN users u ON u.id=m.user_id WHERE o.id=NEW.order_id AND o.total_vnd=NEW.amount_vnd AND m.active AND ((NEW.kind='CASH' AND o.fulfillment='PICKUP' AND m.can_cash) OR (NEW.kind='COD' AND o.fulfillment='DELIVERY' AND o.cod_authorized AND m.can_deliver AND o.delivery_assigned_to=NEW.cashier_id)) AND u.status='ACTIVE'
   AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=m.user_id AND p.code=CASE WHEN NEW.kind='COD' THEN 'DELIVERY_ASSIGNED_UPDATE' ELSE 'ORDER_STORE_READ' END)
   AND EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=o.id AND c.actor_id=NEW.cashier_id AND c.store_id=o.store_id AND c.operation=CASE WHEN NEW.kind='COD' THEN 'COD' ELSE 'CASH' END)
   AND EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_ref=o.id::text AND a.resource_type='MVP_ORDER' AND a.action=CASE WHEN NEW.kind='COD' THEN 'MVP_COD_RECEIVED' ELSE 'MVP_CASH_RECEIVED' END AND a.actor_ref=NEW.cashier_id::text AND a.outcome='SUCCESS'))
 THEN RAISE EXCEPTION 'Cash receipt requires current cashier,command and audit' USING ERRCODE='23514';END IF;RETURN NEW;END $$;

CREATE FUNCTION table_service_receipt_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.table_bill_id IS NOT NULL AND NOT EXISTS (
   SELECT 1 FROM table_service_bills b JOIN table_service_sessions s ON s.id=b.session_id
   WHERE b.id=NEW.table_bill_id AND b.paid_at IS NOT NULL AND b.voided_at IS NULL AND b.total_vnd=NEW.amount_vnd
   AND s.state='PAID' AND b.paid_at=NEW.received_at
   AND EXISTS (
     SELECT 1 FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id
     WHERE m.store_id=s.store_id AND u.id=NEW.cashier_id AND u.status='ACTIVE' AND m.active AND m.can_cash
       AND store_job_permission(u.id,'ORDER_STORE_READ') AND NOT store_has_owner_binding(u.id,s.store_id)
   )
   AND EXISTS (SELECT 1 FROM mvp_commands c WHERE c.resource_id=s.id AND c.actor_id=NEW.cashier_id
     AND c.store_id=s.store_id AND c.operation='TABLE_SESSION_collect')
   AND EXISTS (SELECT 1 FROM audit_events a WHERE a.resource_ref=s.id::text AND a.resource_type='TABLE_SESSION'
     AND a.actor_ref=NEW.cashier_id::text AND a.action='TABLE_SESSION_collect' AND a.outcome='SUCCESS')
   AND NOT EXISTS (
      SELECT 1 FROM mvp_orders o WHERE o.table_session_id=s.id AND o.state NOT IN ('CANCELLED','EXPIRED')
       AND (o.state<>'COMPLETED' OR o.paid_at IS DISTINCT FROM b.paid_at))
   AND b.total_vnd=(SELECT sum(o.total_vnd) FROM mvp_orders o WHERE o.table_session_id=s.id AND o.state='COMPLETED')
 ) THEN RAISE EXCEPTION 'Invalid table receipt evidence' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER table_service_receipt_guard AFTER INSERT ON mvp_cash_receipts
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION table_service_receipt_guard();

CREATE OR REPLACE FUNCTION pos_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.intake_source='WALK_IN' AND NOT EXISTS (
   SELECT 1 FROM order_requests r JOIN pos_request_entries p ON p.request_id=r.id JOIN pos_quotes q ON q.id=p.quote_id
   JOIN order_request_staff_memberships m ON m.user_id=p.actor_id AND m.store_id=p.store_id JOIN users u ON u.id=m.user_id
   WHERE r.id=NEW.id AND r.state='ACCEPTED_AWAITING_PAYMENT' AND r.accepted_by=p.actor_id AND r.store_id=p.store_id
     AND q.actor_id=p.actor_id AND q.store_id=p.store_id AND q.total_vnd=r.total_vnd AND q.created_at<=r.created_at AND r.created_at<=q.expires_at
     AND q.table_session_id IS NOT DISTINCT FROM p.table_session_id
     AND q.lines=(SELECT jsonb_agg(l.snapshot ORDER BY l.line_no) FROM order_request_lines l WHERE l.request_id=r.id)
     AND u.status='ACTIVE' AND m.active AND m.can_accept AND store_job_permission(m.user_id,'ORDER_CONFIRM')
     AND store_job_permission(m.user_id,'ORDER_STORE_READ') AND NOT store_has_owner_binding(m.user_id,m.store_id)
 ) THEN RAISE EXCEPTION 'POS request requires current scoped authority and matching quote' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION mvp_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.request_id,NEW.store_id,NEW.customer_id,NEW.total_vnd,NEW.currency,NEW.product_type,NEW.recipe_version_id,NEW.accepted_by,NEW.created_at,NEW.expires_at,NEW.fulfillment,NEW.cod_authorized,NEW.intended_payment_method)
 IS DISTINCT FROM ROW(OLD.id,OLD.request_id,OLD.store_id,OLD.customer_id,OLD.total_vnd,OLD.currency,OLD.product_type,OLD.recipe_version_id,OLD.accepted_by,OLD.created_at,OLD.expires_at,OLD.fulfillment,OLD.cod_authorized,OLD.intended_payment_method)
 OR NEW.table_session_id IS DISTINCT FROM OLD.table_session_id
 OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Immutable order identity/version' USING ERRCODE='23514'; END IF;
 IF NOT ((OLD.state='WAITING_PAYMENT' AND NEW.state IN ('READY_TO_PREPARE','CANCELLED','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state IN ('IN_PREPARATION','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state='CANCELLED' AND (OLD.cod_authorized OR OLD.table_session_id IS NOT NULL) AND OLD.paid_at IS NULL AND OLD.started_at IS NULL)
 OR (OLD.state='IN_PREPARATION' AND NEW.state IN ('READY_FOR_PICKUP','READY_FOR_DELIVERY'))
 OR (OLD.state='READY_FOR_PICKUP' AND NEW.state='COMPLETED')
 OR (OLD.state='READY_FOR_DELIVERY' AND NEW.state='OUT_FOR_DELIVERY')
 OR (OLD.state='OUT_FOR_DELIVERY' AND NEW.state IN ('DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID'))
 OR (OLD.table_session_id IS NOT NULL AND OLD.state='COMPLETED' AND NEW.state=OLD.state AND OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL)
 OR (OLD.state='OUT_FOR_DELIVERY' AND NEW.state=OLD.state AND OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL)
 OR (OLD.state IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') AND NEW.state=OLD.state AND NEW.delivery_assigned_to IS DISTINCT FROM OLD.delivery_assigned_to AND NEW.delivery_assignment_version=OLD.delivery_assignment_version+1)
 OR (OLD.state='IN_PREPARATION' AND NEW.state=OLD.state AND EXISTS(SELECT 1 FROM mvp_order_work WHERE order_id=OLD.id AND completed))
 OR (OLD.state IN ('DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') AND NEW.state=OLD.state AND OLD.exception_reviewed_at IS NULL AND NEW.exception_reviewed_at IS NOT NULL)
 OR (OLD.state IN ('READY_TO_PREPARE','IN_PREPARATION') AND NEW.state=OLD.state AND NEW.assigned_to IS DISTINCT FROM OLD.assigned_to)) THEN
 RAISE EXCEPTION 'Invalid operational state transition' USING ERRCODE='23514';END IF;
 IF ROW(NEW.paid_at,NEW.started_at,NEW.ready_at,NEW.completed_at) IS DISTINCT FROM ROW(OLD.paid_at,OLD.started_at,OLD.ready_at,OLD.completed_at)
 AND NOT ((OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL AND (NEW.state IN ('READY_TO_PREPARE','OUT_FOR_DELIVERY') OR (OLD.table_session_id IS NOT NULL AND OLD.state='COMPLETED' AND NEW.state='COMPLETED')) AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.started_at IS NULL AND NEW.started_at IS NOT NULL AND NEW.state='IN_PREPARATION' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.ready_at IS NULL AND NEW.ready_at IS NOT NULL AND NEW.state IN ('READY_FOR_PICKUP','READY_FOR_DELIVERY') AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.completed_at IS NULL AND NEW.completed_at IS NOT NULL AND NEW.state='COMPLETED' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at)) THEN RAISE EXCEPTION 'Operational timestamps immutable' USING ERRCODE='23514';END IF;
 IF OLD.delivered_at IS NOT NULL AND NEW.delivered_at IS DISTINCT FROM OLD.delivered_at
 OR OLD.delivery_failed_at IS NOT NULL AND NEW.delivery_failed_at IS DISTINCT FROM OLD.delivery_failed_at
 OR OLD.exception_reason IS NOT NULL AND NEW.exception_reason IS DISTINCT FROM OLD.exception_reason
 OR OLD.exception_reviewed_at IS NOT NULL AND ROW(NEW.exception_reviewed_at,NEW.exception_reviewed_by,NEW.exception_review_note) IS DISTINCT FROM ROW(OLD.exception_reviewed_at,OLD.exception_reviewed_by,OLD.exception_review_note)
 THEN RAISE EXCEPTION 'Delivery evidence immutable' USING ERRCODE='23514';END IF;
 IF NEW.delivery_assigned_to IS DISTINCT FROM OLD.delivery_assigned_to THEN
  IF NEW.state<>OLD.state OR OLD.fulfillment<>'DELIVERY' OR (OLD.paid_at IS NOT NULL AND OLD.intended_payment_method <> 'VNPAY_SANDBOX') OR OLD.state NOT IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') OR NEW.delivery_assigned_to IS NULL OR NEW.delivery_assignment_version<>OLD.delivery_assignment_version+1
  THEN RAISE EXCEPTION 'Separate versioned delivery assignment required' USING ERRCODE='23514';END IF;
 ELSIF NEW.delivery_assignment_version<>OLD.delivery_assignment_version THEN RAISE EXCEPTION 'Assignment revision cannot drift' USING ERRCODE='23514';END IF;
 IF OLD.delivered_at IS NULL AND NEW.delivered_at IS NOT NULL AND NOT(OLD.state='OUT_FOR_DELIVERY' AND NEW.state='DELIVERED')
 OR OLD.delivery_failed_at IS NULL AND NEW.delivery_failed_at IS NOT NULL AND NOT(OLD.state='OUT_FOR_DELIVERY' AND NEW.state IN ('DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID'))
 THEN RAISE EXCEPTION 'Delivery timestamps require their transition' USING ERRCODE='23514';END IF;
 RETURN NEW;END $$;

CREATE OR REPLACE FUNCTION mvp_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 IF TG_TABLE_NAME='mvp_orders' THEN o=NEW; ELSE
  IF NEW.order_id IS NULL THEN RETURN NEW; END IF;
  SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id; END IF;
 IF NOT EXISTS(SELECT 1 FROM order_requests r WHERE r.id=o.request_id AND r.accepted_order_id=o.id AND r.customer_id IS NOT DISTINCT FROM o.customer_id AND r.store_id=o.store_id AND r.total_vnd=o.total_vnd AND r.intended_payment_method=o.intended_payment_method)
 OR (o.table_session_id IS DISTINCT FROM (SELECT p.table_session_id FROM pos_request_entries p WHERE p.request_id=o.request_id))
 OR (o.table_session_id IS NOT NULL AND EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id))
 OR (o.table_session_id IS NOT NULL AND o.paid_at IS NOT NULL AND NOT EXISTS(
     SELECT 1 FROM table_service_bills b JOIN mvp_cash_receipts p ON p.table_bill_id=b.id
     WHERE b.session_id=o.table_session_id AND b.paid_at=o.paid_at))
 OR NOT EXISTS(SELECT 1 FROM mvp_order_events e WHERE e.order_id=o.id AND e.state=o.state)
 OR NOT EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id)
 OR EXISTS(SELECT 1 FROM mvp_order_work w JOIN order_request_lines l ON l.request_id=w.request_id AND l.line_no=w.line_no WHERE w.order_id=o.id AND (w.request_id<>o.request_id OR w.quantity<>l.quantity OR w.recipe_version_id<>(l.snapshot#>>'{pricing,recipeVersionId}')::uuid))
 OR (SELECT count(*) FROM mvp_order_work w WHERE w.order_id=o.id)<>(SELECT line_count FROM order_requests WHERE id=o.request_id)
 OR (o.ready_at IS NOT NULL AND EXISTS(SELECT 1 FROM mvp_order_work w WHERE w.order_id=o.id AND NOT w.completed))
 OR EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND (p.amount_vnd<>o.total_vnd OR o.paid_at IS NULL))
 OR EXISTS(SELECT 1 FROM mvp_vnpay_evidence e JOIN mvp_vnpay_attempts a ON a.order_id=e.order_id
   WHERE e.order_id=o.id AND (e.merchant<>a.merchant OR o.intended_payment_method<>'VNPAY_SANDBOX'
      OR e.disposition='APPLIED' AND (o.paid_at IS DISTINCT FROM e.received_at OR e.amount_minor<>o.total_vnd::numeric*100 OR e.received_at>=o.expires_at)))
 OR (o.intended_payment_method='VNPAY_SANDBOX' AND EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id))
 OR (o.table_session_id IS NULL AND o.paid_at IS NOT NULL AND o.intended_payment_method<>'VNPAY_SANDBOX' AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd AND p.kind=CASE WHEN o.fulfillment='DELIVERY' THEN 'COD' ELSE 'CASH' END AND p.currency='VND'))
 OR ((o.paid_at IS NOT NULL AND o.intended_payment_method='VNPAY_SANDBOX') IS DISTINCT FROM
     EXISTS(SELECT 1 FROM mvp_vnpay_evidence e WHERE e.order_id=o.id AND e.disposition='APPLIED' AND e.amount_minor=o.total_vnd::numeric*100 AND e.received_at=o.paid_at AND e.received_at<o.expires_at))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
