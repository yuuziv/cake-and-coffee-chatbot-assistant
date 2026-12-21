-- A customer may explicitly cancel an UNADMITTED intent and consent to a new quote.
-- Durable key replay always resolves its original request; a quote is single-use forever.
ALTER TABLE order_requests DROP CONSTRAINT order_requests_customer_id_cart_id_cart_version_key;
CREATE UNIQUE INDEX order_request_one_live_cart_intent ON order_requests(customer_id,cart_id,cart_version) WHERE state<>'CUSTOMER_CANCELLED';
CREATE UNIQUE INDEX order_request_quote_single_use ON order_requests(quote_id) WHERE quote_id IS NOT NULL;
CREATE OR REPLACE FUNCTION mvp_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.id,NEW.request_id,NEW.store_id,NEW.customer_id,NEW.total_vnd,NEW.currency,NEW.product_type,NEW.recipe_version_id,NEW.accepted_by,NEW.created_at,NEW.expires_at,NEW.fulfillment,NEW.cod_authorized,NEW.intended_payment_method)
 IS DISTINCT FROM ROW(OLD.id,OLD.request_id,OLD.store_id,OLD.customer_id,OLD.total_vnd,OLD.currency,OLD.product_type,OLD.recipe_version_id,OLD.accepted_by,OLD.created_at,OLD.expires_at,OLD.fulfillment,OLD.cod_authorized,OLD.intended_payment_method)
 OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Immutable order identity/version' USING ERRCODE='23514'; END IF;
 IF NOT ((OLD.state='WAITING_PAYMENT' AND NEW.state IN ('READY_TO_PREPARE','CANCELLED','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state IN ('IN_PREPARATION','EXPIRED'))
 OR (OLD.state='READY_TO_PREPARE' AND NEW.state='CANCELLED' AND OLD.cod_authorized AND OLD.paid_at IS NULL AND OLD.started_at IS NULL)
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
 IF NEW.delivery_assigned_to IS DISTINCT FROM OLD.delivery_assigned_to THEN
  IF NEW.state<>OLD.state OR OLD.fulfillment<>'DELIVERY' OR OLD.paid_at IS NOT NULL OR OLD.state NOT IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') OR NEW.delivery_assigned_to IS NULL OR NEW.delivery_assignment_version<>OLD.delivery_assignment_version+1
  THEN RAISE EXCEPTION 'Separate versioned delivery assignment required' USING ERRCODE='23514';END IF;
 ELSIF NEW.delivery_assignment_version<>OLD.delivery_assignment_version THEN RAISE EXCEPTION 'Assignment revision cannot drift' USING ERRCODE='23514';END IF;
 IF OLD.delivered_at IS NULL AND NEW.delivered_at IS NOT NULL AND NOT(OLD.state='OUT_FOR_DELIVERY' AND NEW.state='DELIVERED')
 OR OLD.delivery_failed_at IS NULL AND NEW.delivery_failed_at IS NOT NULL AND NOT(OLD.state='OUT_FOR_DELIVERY' AND NEW.state IN ('DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID'))
 THEN RAISE EXCEPTION 'Delivery timestamps require their transition' USING ERRCODE='23514';END IF;
 RETURN NEW;END $$;
