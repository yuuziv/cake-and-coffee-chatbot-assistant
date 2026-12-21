-- Full Demo Sandbox P01 walk-in QR; preserve existing immutable evidence and admission.
ALTER TABLE order_requests DROP CONSTRAINT order_requests_payment_method;
ALTER TABLE order_requests ADD CONSTRAINT order_requests_payment_method_v48 CHECK(
  (fulfillment='PICKUP' AND delivery_fee_vnd=0 AND delivery_snapshot IS NULL
   AND (intended_payment_method='CASH_AT_COUNTER' OR
     (intended_payment_method='VNPAY_SANDBOX' AND (
       (intake_source='CUSTOMER' AND customer_id IS NOT NULL AND quote_id IS NOT NULL)
       OR (intake_source='WALK_IN' AND customer_id IS NULL AND quote_id IS NULL)))))
  OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND delivery_snapshot IS NOT NULL AND quote_id IS NOT NULL));
ALTER TABLE mvp_orders DROP CONSTRAINT mvp_orders_payment_method;
ALTER TABLE mvp_orders ADD CONSTRAINT mvp_orders_payment_method_v48 CHECK(
  (fulfillment='PICKUP' AND NOT cod_authorized AND (intended_payment_method='CASH_AT_COUNTER' OR
    (intended_payment_method='VNPAY_SANDBOX' AND product_type='MADE_TO_ORDER_DRINK')))
  OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND cod_authorized));
-- V46 mvp_order_complete checks exact amount, order/request identity, one receipt and inventory.
CREATE OR REPLACE FUNCTION pos_request_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.intake_source='WALK_IN' AND NOT EXISTS(
 SELECT 1 FROM order_requests r JOIN pos_request_entries p ON p.request_id=r.id JOIN pos_quotes q ON q.id=p.quote_id
 JOIN order_request_staff_memberships m ON m.user_id=p.actor_id AND m.store_id=p.store_id JOIN users u ON u.id=m.user_id
 WHERE r.id=NEW.id AND r.state='ACCEPTED_AWAITING_PAYMENT' AND r.accepted_by=p.actor_id AND r.store_id=p.store_id
 AND q.actor_id=p.actor_id AND q.store_id=p.store_id AND q.total_vnd=r.total_vnd AND q.created_at<=r.created_at AND r.created_at<=q.expires_at
 AND q.lines=(SELECT jsonb_agg(l.snapshot ORDER BY l.line_no) FROM order_request_lines l WHERE l.request_id=r.id)
 AND u.status='ACTIVE' AND m.active AND m.can_accept AND store_job_permission(m.user_id,'ORDER_CONFIRM') AND store_job_permission(m.user_id,'ORDER_STORE_READ')
 AND (r.intended_payment_method<>'VNPAY_SANDBOX' OR m.can_cash)
 AND NOT store_has_owner_binding(m.user_id,m.store_id)) THEN RAISE EXCEPTION 'Walk-in requires current non-Owner Sales authority and complete admission' USING ERRCODE='23514'; END IF; RETURN NEW; END $$;
