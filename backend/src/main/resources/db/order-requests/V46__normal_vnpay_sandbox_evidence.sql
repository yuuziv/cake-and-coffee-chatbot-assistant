-- Extend only payment-method constraints. V45 order completeness has all its other predicates preserved.
ALTER TABLE customer_checkout_quotes ADD COLUMN payment_method TEXT;
-- The existing immutable quote trigger blocks ordinary changes. Preserve old rows and infer the historical method.
ALTER TABLE customer_checkout_quotes ADD CHECK(payment_method IS NULL OR
    (payment_method='VNPAY_SANDBOX' AND fulfillment='PICKUP'));
DO $$ DECLARE c RECORD; BEGIN
  FOR c IN SELECT conname, conrelid::regclass AS table_name FROM pg_constraint
    WHERE conrelid IN ('order_requests'::regclass,'mvp_orders'::regclass)
    AND contype='c' AND pg_get_constraintdef(oid) LIKE '%intended_payment_method%'
  LOOP EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I',c.table_name,c.conname); END LOOP;
END $$;
ALTER TABLE order_requests ADD CONSTRAINT order_requests_payment_method CHECK(
  (fulfillment='PICKUP' AND delivery_fee_vnd=0 AND delivery_snapshot IS NULL
    AND (intended_payment_method='CASH_AT_COUNTER' OR
     (intended_payment_method='VNPAY_SANDBOX' AND intake_source='CUSTOMER' AND customer_id IS NOT NULL AND quote_id IS NOT NULL)))
  OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND delivery_snapshot IS NOT NULL AND quote_id IS NOT NULL));
ALTER TABLE mvp_orders ADD CONSTRAINT mvp_orders_payment_method CHECK(
  (fulfillment='PICKUP' AND NOT cod_authorized AND (intended_payment_method='CASH_AT_COUNTER' OR
    (intended_payment_method='VNPAY_SANDBOX' AND customer_id IS NOT NULL AND product_type='MADE_TO_ORDER_DRINK')))
  OR (fulfillment='DELIVERY' AND intended_payment_method='CASH_ON_DELIVERY' AND cod_authorized));
CREATE TABLE mvp_vnpay_attempts(
  order_id UUID PRIMARY KEY REFERENCES mvp_orders(id),
  reference TEXT NOT NULL UNIQUE CHECK(reference ~ '^[a-f0-9]{32}$'),
  merchant TEXT NOT NULL CHECK(merchant ~ '^[A-Za-z0-9]{8}$'),
  created_at TIMESTAMPTZ NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL CHECK(expires_at>created_at)
);
CREATE TABLE mvp_vnpay_query_limits(
 order_id UUID PRIMARY KEY REFERENCES mvp_vnpay_attempts(order_id),
 queried_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE mvp_vnpay_evidence(
  id UUID PRIMARY KEY,
  order_id UUID NOT NULL REFERENCES mvp_vnpay_attempts(order_id),
  merchant TEXT NOT NULL,
  provider_no TEXT NOT NULL CHECK(provider_no ~ '^[0-9]{1,15}$'),
  amount_minor BIGINT NOT NULL CHECK(amount_minor BETWEEN 1 AND 999999999999),
  response_code TEXT NOT NULL CHECK(response_code ~ '^[0-9]{2}$'),
  transaction_status TEXT NOT NULL CHECK(transaction_status ~ '^[0-9]{2}$'),
  disposition TEXT NOT NULL CHECK(disposition IN ('APPLIED','DECLINED','RECONCILIATION')),
  received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  UNIQUE(order_id,provider_no,amount_minor,response_code,transaction_status),
  CHECK(disposition<>'APPLIED' OR (response_code='00' AND transaction_status='00' AND provider_no ~ '^[1-9]'))
);
CREATE UNIQUE INDEX mvp_vnpay_order_receipt ON mvp_vnpay_evidence(order_id) WHERE disposition='APPLIED';
CREATE UNIQUE INDEX mvp_vnpay_provider_receipt ON mvp_vnpay_evidence(merchant,provider_no) WHERE disposition='APPLIED';
CREATE TRIGGER mvp_vnpay_attempt_immutable BEFORE UPDATE OR DELETE ON mvp_vnpay_attempts FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER mvp_vnpay_evidence_immutable BEFORE UPDATE OR DELETE ON mvp_vnpay_evidence FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER mvp_vnpay_attempt_no_truncate BEFORE TRUNCATE ON mvp_vnpay_attempts FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER mvp_vnpay_evidence_no_truncate BEFORE TRUNCATE ON mvp_vnpay_evidence FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE OR REPLACE FUNCTION customer_request_quote_consistency() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.quote_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM customer_checkout_quotes q WHERE q.id=NEW.quote_id
 AND q.customer_id=NEW.customer_id AND q.store_id=NEW.store_id AND q.cart_id=NEW.cart_id AND q.cart_version=NEW.cart_version
 AND coalesce(q.payment_method,CASE WHEN q.fulfillment='PICKUP' THEN 'CASH_AT_COUNTER' ELSE 'CASH_ON_DELIVERY' END)=NEW.intended_payment_method AND q.fulfillment=NEW.fulfillment AND q.subtotal_vnd=NEW.subtotal_vnd AND q.fee_vnd=NEW.delivery_fee_vnd AND q.total_vnd=NEW.total_vnd
 AND q.address_snapshot IS NOT DISTINCT FROM NEW.delivery_snapshot AND NEW.created_at<=q.expires_at)
 THEN RAISE EXCEPTION 'Owned immutable quote must match request snapshot' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE OR REPLACE FUNCTION mvp_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 IF TG_TABLE_NAME='mvp_orders' THEN o=NEW; ELSE SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id; END IF;
 IF NOT EXISTS(SELECT 1 FROM order_requests r WHERE r.id=o.request_id AND r.accepted_order_id=o.id AND r.customer_id IS NOT DISTINCT FROM o.customer_id AND r.store_id=o.store_id AND r.total_vnd=o.total_vnd AND r.intended_payment_method=o.intended_payment_method)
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
 OR (o.paid_at IS NOT NULL AND o.intended_payment_method<>'VNPAY_SANDBOX' AND NOT EXISTS(SELECT 1 FROM mvp_cash_receipts p WHERE p.order_id=o.id AND p.amount_vnd=o.total_vnd AND p.kind=CASE WHEN o.fulfillment='DELIVERY' THEN 'COD' ELSE 'CASH' END AND p.currency='VND'))
 OR ((o.paid_at IS NOT NULL AND o.intended_payment_method='VNPAY_SANDBOX') IS DISTINCT FROM
     EXISTS(SELECT 1 FROM mvp_vnpay_evidence e WHERE e.order_id=o.id AND e.disposition='APPLIED' AND e.amount_minor=o.total_vnd::numeric*100 AND e.received_at=o.paid_at AND e.received_at<o.expires_at))
 OR EXISTS(SELECT 1 FROM mvp_reservations r WHERE r.order_id=o.id AND r.state<>CASE WHEN o.state IN ('CANCELLED','EXPIRED') THEN 'RELEASED' WHEN o.started_at IS NOT NULL THEN 'CONSUMED' ELSE 'HELD' END)
 THEN RAISE EXCEPTION 'Operational order/reservation/payment/event incomplete' USING ERRCODE='23514';END IF;RETURN NEW;END $$;


CREATE CONSTRAINT TRIGGER mvp_vnpay_order_complete AFTER INSERT ON mvp_vnpay_evidence
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_order_complete();
