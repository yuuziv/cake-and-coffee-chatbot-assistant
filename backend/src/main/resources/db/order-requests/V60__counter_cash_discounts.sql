ALTER TABLE table_service_bills
 ADD COLUMN discount_vnd bigint NOT NULL DEFAULT 0,
 ADD COLUMN discount_mode text,
 ADD COLUMN discount_value numeric(21,2),
 ADD COLUMN discount_actor_id uuid REFERENCES users(id),
 ADD CONSTRAINT table_discount_evidence CHECK (
   (discount_vnd=0 AND discount_mode IS NULL AND discount_value IS NULL AND discount_actor_id IS NULL)
   OR (discount_vnd>0 AND discount_vnd<total_vnd AND paid_at IS NOT NULL AND voided_at IS NULL
       AND discount_mode IS NOT NULL AND discount_value IS NOT NULL AND discount_actor_id IS NOT NULL
       AND ((discount_mode='AMOUNT' AND discount_value=discount_vnd)
          OR (discount_mode='PERCENT' AND discount_value>0 AND discount_value<100
              AND discount_vnd=round(total_vnd*discount_value/100))))
 );

CREATE FUNCTION table_paid_bill_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.paid_at IS NOT NULL THEN RAISE EXCEPTION 'Paid table bill cannot be changed' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER table_paid_bill_immutable BEFORE UPDATE ON table_service_bills
 FOR EACH ROW EXECUTE FUNCTION table_paid_bill_immutable();

CREATE OR REPLACE FUNCTION table_service_receipt_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.table_bill_id IS NOT NULL AND NOT EXISTS (
   SELECT 1 FROM table_service_bills b JOIN table_service_sessions s ON s.id=b.session_id
   WHERE b.id=NEW.table_bill_id AND b.paid_at IS NOT NULL AND b.voided_at IS NULL AND b.total_vnd-b.discount_vnd=NEW.amount_vnd AND (b.discount_vnd=0 OR b.discount_actor_id=NEW.cashier_id)
   AND s.state IN ('PAID','CLOSED') AND b.paid_at=NEW.received_at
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

CREATE OR REPLACE VIEW mvp_cash_order_allocations AS
 SELECT id,order_id,cashier_id,amount_vnd,currency,kind,received_at FROM mvp_cash_receipts WHERE order_id IS NOT NULL
 UNION ALL
 SELECT id,order_id,cashier_id,
   (base + CASE WHEN row_number() OVER (PARTITION BY id ORDER BY fraction DESC,order_id)
                          <= receipt_amount-sum(base) OVER (PARTITION BY id) THEN 1 ELSE 0 END)::bigint AS amount_vnd,
   currency,kind,received_at
 FROM (
   SELECT p.id,o.id order_id,p.cashier_id,p.amount_vnd receipt_amount,p.currency,p.kind,p.received_at,
      CASE WHEN b.discount_vnd=0 THEN o.total_vnd
        ELSE div(o.total_vnd::numeric*p.amount_vnd,b.total_vnd) END base,
      CASE WHEN b.discount_vnd=0 THEN 0
        ELSE mod(o.total_vnd::numeric*p.amount_vnd,b.total_vnd) END fraction
   FROM mvp_cash_receipts p JOIN table_service_bills b ON b.id=p.table_bill_id
   JOIN mvp_orders o ON o.table_session_id=b.session_id AND o.state='COMPLETED' AND o.paid_at=b.paid_at
 ) allocations;

ALTER TABLE mvp_orders
 ADD COLUMN discount_vnd bigint NOT NULL DEFAULT 0,
 ADD COLUMN discount_mode text,
 ADD COLUMN discount_value numeric(21,2),
 ADD COLUMN discount_actor_id uuid REFERENCES users(id),
 ADD CONSTRAINT walkin_discount_evidence CHECK (
   (discount_vnd=0 AND discount_mode IS NULL AND discount_value IS NULL AND discount_actor_id IS NULL)
   OR (discount_vnd>0 AND discount_vnd<total_vnd AND paid_at IS NOT NULL AND table_session_id IS NULL
       AND fulfillment='PICKUP' AND intended_payment_method='CASH_AT_COUNTER'
       AND discount_mode IS NOT NULL AND discount_value IS NOT NULL AND discount_actor_id IS NOT NULL
       AND ((discount_mode='AMOUNT' AND discount_value=discount_vnd)
          OR (discount_mode='PERCENT' AND discount_value>0 AND discount_value<100
              AND discount_vnd=round(total_vnd*discount_value/100))))
 );

CREATE FUNCTION walkin_cash_discount_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.paid_at IS NOT NULL AND
     (NEW.discount_vnd,NEW.discount_mode,NEW.discount_value,NEW.discount_actor_id) IS DISTINCT FROM
     (OLD.discount_vnd,OLD.discount_mode,OLD.discount_value,OLD.discount_actor_id)
 THEN RAISE EXCEPTION 'Paid order adjustment cannot be changed' USING ERRCODE='23514'; END IF;
 IF NEW.discount_vnd>0 AND NOT EXISTS (
    SELECT 1 FROM pos_request_entries p JOIN order_requests r ON r.id=p.request_id
    WHERE p.request_id=NEW.request_id AND p.table_session_id IS NULL AND p.service_mode='TAKEAWAY'
      AND r.intake_source='WALK_IN'
 ) THEN RAISE EXCEPTION 'Discount requires a takeaway POS order' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER walkin_cash_discount_scope BEFORE UPDATE ON mvp_orders
 FOR EACH ROW EXECUTE FUNCTION walkin_cash_discount_scope();

CREATE OR REPLACE FUNCTION mvp_cash_audit_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.table_bill_id IS NOT NULL THEN RETURN NEW; END IF;
 IF NOT EXISTS(SELECT 1 FROM mvp_orders o JOIN order_request_staff_memberships m ON m.store_id=o.store_id AND m.user_id=NEW.cashier_id
   JOIN users u ON u.id=m.user_id WHERE o.id=NEW.order_id AND o.total_vnd-o.discount_vnd=NEW.amount_vnd AND (o.discount_vnd=0 OR o.discount_actor_id=NEW.cashier_id) AND m.active AND ((NEW.kind='CASH' AND o.fulfillment='PICKUP' AND m.can_cash) OR (NEW.kind='COD' AND o.fulfillment='DELIVERY' AND o.cod_authorized AND m.can_deliver AND o.delivery_assigned_to=NEW.cashier_id)) AND u.status='ACTIVE'
   AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=m.user_id AND p.code=CASE WHEN NEW.kind='COD' THEN 'DELIVERY_ASSIGNED_UPDATE' ELSE 'ORDER_STORE_READ' END)
   AND EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=o.id AND c.actor_id=NEW.cashier_id AND c.store_id=o.store_id AND c.operation=CASE WHEN NEW.kind='COD' THEN 'COD' ELSE 'CASH' END)
   AND EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_ref=o.id::text AND a.resource_type='MVP_ORDER' AND a.action=CASE WHEN NEW.kind='COD' THEN 'MVP_COD_RECEIVED' ELSE 'MVP_CASH_RECEIVED' END AND a.actor_ref=NEW.cashier_id::text AND a.outcome='SUCCESS'))
 THEN RAISE EXCEPTION 'Cash receipt requires current cashier,command and audit' USING ERRCODE='23514';END IF;RETURN NEW;END $$;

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
 OR EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND (p.amount_vnd<>o.total_vnd-o.discount_vnd OR o.paid_at IS NULL))
 OR EXISTS(SELECT 1 FROM mvp_vnpay_evidence e JOIN mvp_vnpay_attempts a ON a.order_id=e.order_id
   WHERE e.order_id=o.id AND (e.merchant<>a.merchant OR o.intended_payment_method<>'VNPAY_SANDBOX'
      OR e.disposition='APPLIED' AND (o.paid_at IS DISTINCT FROM e.received_at OR e.amount_minor<>o.total_vnd::numeric*100 OR e.received_at>=o.expires_at)))
 OR (o.intended_payment_method='VNPAY_SANDBOX' AND EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id))
 OR (o.table_session_id IS NULL AND o.paid_at IS NOT NULL AND o.intended_payment_method<>'VNPAY_SANDBOX' AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd-o.discount_vnd AND p.kind=CASE WHEN o.fulfillment='DELIVERY' THEN 'COD' ELSE 'CASH' END AND p.currency='VND'))
 OR ((o.paid_at IS NOT NULL AND o.intended_payment_method='VNPAY_SANDBOX') IS DISTINCT FROM
     EXISTS(SELECT 1 FROM mvp_vnpay_evidence e WHERE e.order_id=o.id AND e.disposition='APPLIED' AND e.amount_minor=o.total_vnd::numeric*100 AND e.received_at=o.paid_at AND e.received_at<o.expires_at))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
