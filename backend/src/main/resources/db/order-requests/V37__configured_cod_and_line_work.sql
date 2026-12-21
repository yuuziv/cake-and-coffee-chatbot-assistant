-- COD is enabled only by an explicit active operator delivery-zone policy; no default approval.
ALTER TABLE order_request_staff_memberships ADD COLUMN can_deliver BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE mvp_orders ADD COLUMN fulfillment TEXT NOT NULL DEFAULT 'PICKUP',
 ADD COLUMN cod_authorized BOOLEAN NOT NULL DEFAULT false,
 ADD COLUMN delivery_assigned_to UUID REFERENCES users(id),ADD COLUMN delivery_assignment_version BIGINT NOT NULL DEFAULT 0 CHECK(delivery_assignment_version>=0),
 ADD COLUMN delivered_at TIMESTAMPTZ,ADD COLUMN delivery_failed_at TIMESTAMPTZ,ADD COLUMN exception_reason TEXT,
 ADD COLUMN exception_reviewed_by UUID REFERENCES users(id),ADD COLUMN exception_reviewed_at TIMESTAMPTZ,ADD COLUMN exception_review_note TEXT;
DO $$ DECLARE c RECORD; BEGIN
 FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='mvp_orders'::regclass AND contype='c'
 AND (pg_get_constraintdef(oid) LIKE '%state%' OR pg_get_constraintdef(oid) LIKE '%intended_payment_method%') LOOP EXECUTE format('ALTER TABLE mvp_orders DROP CONSTRAINT %I',c.conname);END LOOP;
 FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='mvp_cash_receipts'::regclass AND contype='c' AND pg_get_constraintdef(oid) LIKE '%kind%' LOOP EXECUTE format('ALTER TABLE mvp_cash_receipts DROP CONSTRAINT %I',c.conname);END LOOP;
END $$;
ALTER TABLE mvp_orders ADD CHECK(state IN ('WAITING_PAYMENT','READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','CANCELLED','EXPIRED','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID')),
 ADD CHECK((fulfillment='PICKUP' AND intended_payment_method='CASH_AT_COUNTER' AND NOT cod_authorized)
 OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND cod_authorized)),
 ADD CHECK(state NOT IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') OR paid_at IS NOT NULL OR (fulfillment='DELIVERY' AND cod_authorized)),
 ADD CHECK(state NOT IN ('IN_PREPARATION','READY_FOR_PICKUP','COMPLETED','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') OR started_at IS NOT NULL),
 ADD CHECK(state NOT IN ('READY_FOR_PICKUP','COMPLETED','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') OR ready_at IS NOT NULL),
 ADD CHECK(state<>'COMPLETED' OR (fulfillment='PICKUP' AND completed_at IS NOT NULL AND paid_at IS NOT NULL)),
 ADD CHECK(state<>'DELIVERED' OR (fulfillment='DELIVERY' AND delivered_at IS NOT NULL AND paid_at IS NOT NULL)),
 ADD CHECK(state NOT IN ('DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') OR (fulfillment='DELIVERY' AND delivery_failed_at IS NOT NULL AND length(exception_reason) BETWEEN 3 AND 240)),
 ADD CHECK(state<>'DELIVERY_EXCEPTION_PAID' OR paid_at IS NOT NULL),
 ADD CHECK(state<>'DELIVERY_FAILED' OR paid_at IS NULL),
 ADD CHECK(state NOT IN ('READY_FOR_PICKUP','COMPLETED') OR fulfillment='PICKUP'),
 ADD CHECK(state NOT IN ('READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') OR fulfillment='DELIVERY');
ALTER TABLE mvp_cash_receipts ADD CHECK(kind IN ('CASH','COD'));
CREATE TABLE mvp_order_work (
 order_id UUID NOT NULL REFERENCES mvp_orders(id),request_id UUID NOT NULL,line_no INTEGER NOT NULL,
 quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 50),recipe_version_id UUID NOT NULL REFERENCES recipe_versions(id),
 completed BOOLEAN NOT NULL DEFAULT false,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),completed_by UUID REFERENCES users(id),completed_at TIMESTAMPTZ,
 PRIMARY KEY(order_id,line_no),FOREIGN KEY(request_id,line_no) REFERENCES order_request_lines(request_id,line_no),
 CHECK((completed AND completed_at IS NOT NULL AND completed_by IS NOT NULL) OR (NOT completed AND completed_at IS NULL AND completed_by IS NULL))
);
INSERT INTO mvp_order_work(order_id,request_id,line_no,quantity,recipe_version_id,completed,completed_by,completed_at)
 SELECT o.id,o.request_id,l.line_no,l.quantity,(l.snapshot#>>'{pricing,recipeVersionId}')::uuid,o.ready_at IS NOT NULL,
 CASE WHEN o.ready_at IS NOT NULL THEN o.assigned_to END,o.ready_at
 FROM mvp_orders o JOIN order_request_lines l ON l.request_id=o.request_id;
CREATE FUNCTION mvp_work_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.order_id,NEW.request_id,NEW.line_no,NEW.quantity,NEW.recipe_version_id) IS DISTINCT FROM ROW(OLD.order_id,OLD.request_id,OLD.line_no,OLD.quantity,OLD.recipe_version_id)
 OR OLD.completed OR NOT NEW.completed OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Work snapshot/completion immutable' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER mvp_work_guard BEFORE UPDATE OR DELETE ON mvp_order_work FOR EACH ROW EXECUTE FUNCTION mvp_work_guard();
CREATE OR REPLACE FUNCTION mvp_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.request_id,NEW.store_id,NEW.customer_id,NEW.total_vnd,NEW.currency,NEW.product_type,NEW.recipe_version_id,NEW.accepted_by,NEW.created_at,NEW.expires_at,NEW.fulfillment,NEW.cod_authorized,NEW.intended_payment_method)
 IS DISTINCT FROM ROW(OLD.id,OLD.request_id,OLD.store_id,OLD.customer_id,OLD.total_vnd,OLD.currency,OLD.product_type,OLD.recipe_version_id,OLD.accepted_by,OLD.created_at,OLD.expires_at,OLD.fulfillment,OLD.cod_authorized,OLD.intended_payment_method)
 OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Immutable order identity/version' USING ERRCODE='23514'; END IF;
 IF NOT ((OLD.state='WAITING_PAYMENT' AND NEW.state IN ('READY_TO_PREPARE','CANCELLED','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state IN ('IN_PREPARATION','EXPIRED','CANCELLED'))
 OR (OLD.state='IN_PREPARATION' AND NEW.state IN ('READY_FOR_PICKUP','READY_FOR_DELIVERY'))
 OR (OLD.state='READY_FOR_PICKUP' AND NEW.state='COMPLETED')
 OR (OLD.state='READY_FOR_DELIVERY' AND NEW.state='OUT_FOR_DELIVERY')
 OR (OLD.state='OUT_FOR_DELIVERY' AND NEW.state IN ('DELIVERED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID'))
 OR (OLD.state='OUT_FOR_DELIVERY' AND NEW.state=OLD.state AND OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL)
 OR (OLD.state IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') AND NEW.state=OLD.state AND NEW.delivery_assigned_to IS DISTINCT FROM OLD.delivery_assigned_to AND NEW.delivery_assignment_version=OLD.delivery_assignment_version+1)
 OR (OLD.state='IN_PREPARATION' AND NEW.state=OLD.state AND EXISTS(SELECT 1 FROM mvp_order_work WHERE order_id=OLD.id AND completed))
 OR (OLD.state IN ('DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID') AND NEW.state=OLD.state AND OLD.exception_reviewed_at IS NULL AND NEW.exception_reviewed_at IS NOT NULL)
 OR (OLD.state IN ('READY_TO_PREPARE','IN_PREPARATION') AND NEW.state=OLD.state AND NEW.assigned_to IS DISTINCT FROM OLD.assigned_to)) THEN
 RAISE EXCEPTION 'Invalid operational state transition' USING ERRCODE='23514';END IF;
 IF ROW(NEW.paid_at,NEW.started_at,NEW.ready_at,NEW.completed_at) IS DISTINCT FROM ROW(OLD.paid_at,OLD.started_at,OLD.ready_at,OLD.completed_at)
 AND NOT ((OLD.paid_at IS NULL AND NEW.paid_at IS NOT NULL AND NEW.state IN ('READY_TO_PREPARE','OUT_FOR_DELIVERY') AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.started_at IS NULL AND NEW.started_at IS NOT NULL AND NEW.state='IN_PREPARATION' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.ready_at IS NULL AND NEW.ready_at IS NOT NULL AND NEW.state IN ('READY_FOR_PICKUP','READY_FOR_DELIVERY') AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.completed_at IS NOT DISTINCT FROM OLD.completed_at)
 OR (OLD.completed_at IS NULL AND NEW.completed_at IS NOT NULL AND NEW.state='COMPLETED' AND NEW.paid_at IS NOT DISTINCT FROM OLD.paid_at AND NEW.started_at IS NOT DISTINCT FROM OLD.started_at AND NEW.ready_at IS NOT DISTINCT FROM OLD.ready_at)) THEN RAISE EXCEPTION 'Operational timestamps immutable' USING ERRCODE='23514';END IF;
 IF OLD.delivered_at IS NOT NULL AND NEW.delivered_at IS DISTINCT FROM OLD.delivered_at
 OR OLD.delivery_failed_at IS NOT NULL AND NEW.delivery_failed_at IS DISTINCT FROM OLD.delivery_failed_at
 OR OLD.exception_reason IS NOT NULL AND NEW.exception_reason IS DISTINCT FROM OLD.exception_reason
 OR OLD.exception_reviewed_at IS NOT NULL AND ROW(NEW.exception_reviewed_at,NEW.exception_reviewed_by,NEW.exception_review_note) IS DISTINCT FROM ROW(OLD.exception_reviewed_at,OLD.exception_reviewed_by,OLD.exception_review_note)
 THEN RAISE EXCEPTION 'Delivery evidence immutable' USING ERRCODE='23514';END IF;
 RETURN NEW;END $$;
CREATE OR REPLACE FUNCTION mvp_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 IF TG_TABLE_NAME='mvp_orders' THEN o=NEW; ELSE SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id; END IF;
 IF NOT EXISTS(SELECT 1 FROM order_requests r WHERE r.id=o.request_id AND r.accepted_order_id=o.id AND r.customer_id=o.customer_id AND r.store_id=o.store_id AND r.total_vnd=o.total_vnd)
 OR NOT EXISTS(SELECT 1 FROM mvp_order_events e WHERE e.order_id=o.id AND e.state=o.state)
 OR NOT EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id)
 OR EXISTS(SELECT 1 FROM mvp_order_work w JOIN order_request_lines l ON l.request_id=w.request_id AND l.line_no=w.line_no WHERE w.order_id=o.id AND (w.request_id<>o.request_id OR w.quantity<>l.quantity OR w.recipe_version_id<>(l.snapshot#>>'{pricing,recipeVersionId}')::uuid))
 OR (SELECT count(*) FROM mvp_order_work w WHERE w.order_id=o.id)<>(SELECT line_count FROM order_requests WHERE id=o.request_id)
 OR (o.ready_at IS NOT NULL AND EXISTS(SELECT 1 FROM mvp_order_work w WHERE w.order_id=o.id AND NOT w.completed))
 OR EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND (p.amount_vnd<>o.total_vnd OR o.paid_at IS NULL))
 OR (o.paid_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd AND p.kind=CASE WHEN o.fulfillment='DELIVERY' THEN 'COD' ELSE 'CASH' END AND p.currency='VND'))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE OR REPLACE FUNCTION mvp_cash_audit_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM mvp_orders o JOIN order_request_staff_memberships m ON m.store_id=o.store_id AND m.user_id=NEW.cashier_id
   JOIN users u ON u.id=m.user_id WHERE o.id=NEW.order_id AND o.total_vnd=NEW.amount_vnd AND m.active AND ((NEW.kind='CASH' AND o.fulfillment='PICKUP' AND m.can_cash) OR (NEW.kind='COD' AND o.fulfillment='DELIVERY' AND o.cod_authorized AND m.can_deliver AND o.delivery_assigned_to=NEW.cashier_id)) AND u.status='ACTIVE'
   AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=m.user_id AND p.code=CASE WHEN NEW.kind='COD' THEN 'DELIVERY_ASSIGNED_UPDATE' ELSE 'ORDER_STORE_READ' END)
   AND EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=o.id AND c.actor_id=NEW.cashier_id AND c.store_id=o.store_id AND c.operation=CASE WHEN NEW.kind='COD' THEN 'COD' ELSE 'CASH' END)
   AND EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_ref=o.id::text AND a.resource_type='MVP_ORDER' AND a.action=CASE WHEN NEW.kind='COD' THEN 'MVP_COD_RECEIVED' ELSE 'MVP_CASH_RECEIVED' END AND a.actor_ref=NEW.cashier_id::text AND a.outcome='SUCCESS'))
 THEN RAISE EXCEPTION 'Cash receipt requires current cashier,command and audit' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
