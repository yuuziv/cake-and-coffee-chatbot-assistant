-- L1 synthetic dispatch/claim only. No people/roles/grants/scope/activation seeded.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='checkout_validate_order(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
DECLARE o checkout_orders; lot UUID;
BEGIN
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target;
 IF o.item_count<>(SELECT count(*) FROM checkout_order_items WHERE order_id=target) OR
 o.amount_vnd<>(SELECT coalesce(sum(line_vnd),0) FROM checkout_order_items WHERE order_id=target)+coalesce((SELECT fee_vnd FROM delivery_admissions WHERE order_id=target),0) OR
 (SELECT coalesce(sum(quantity),0) FROM checkout_order_items WHERE order_id=target)>50 OR
 NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=target AND version=o.version AND state=o.state) OR
 NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=target AND version=0) OR
 o.stock_count<>(SELECT count(*) FROM checkout_stock_allocations WHERE order_id=target) OR
 o.resource_count<>(SELECT count(*) FROM checkout_resource_allocations WHERE order_id=target) THEN
 RAISE EXCEPTION 'Checkout order incomplete' USING ERRCODE='23514'; END IF;
 IF (SELECT count(*) FROM checkout_order_events WHERE order_id=target)<>o.version+1 OR
  (o.state IN ('PAID_PENDING_REVIEW','REJECTED_UNSTARTED') AND NOT EXISTS(SELECT 1 FROM settlement_applications WHERE order_id=target)) OR
  (o.state='REJECTED_UNSTARTED' AND NOT EXISTS(SELECT 1 FROM settlement_liabilities l JOIN settlement_applications a ON a.effect_id=l.application_id WHERE a.order_id=target)) THEN
  RAISE EXCEPTION 'Missing settlement/disposition history' USING ERRCODE='23514'; END IF;
 FOR lot IN SELECT DISTINCT lot_id FROM checkout_stock_allocations WHERE order_id=target LOOP
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>(SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='PAID_PENDING_REVIEW')-(SELECT coalesce(sum(c.quantity),0) FROM operation_consumptions c JOIN checkout_stock_allocations used ON used.id=c.allocation_id WHERE used.lot_id=lot)-(SELECT coalesce(sum(i.quantity),0) FROM fulfillment_issues i JOIN checkout_stock_allocations issued ON issued.id=i.allocation_id WHERE issued.lot_id=lot) OR b.held<>
   (SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='AWAITING_PAYMENT'))) THEN
   RAISE EXCEPTION 'Checkout held projection mismatch or unowned commitment' USING ERRCODE='23514'; END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id WHERE a.order_id=target AND a.unit_id<>l.unit_id) THEN
 RAISE EXCEPTION 'Checkout lot unit mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations WHERE order_id=target AND (required_until<o.expires_at OR required_until>o.window_until)) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=target AND
  (a.start_at<o.expires_at OR a.end_at>o.window_until OR a.units>r.units)) THEN
 RAISE EXCEPTION 'Checkout allocation outside held planning interval or physical units' USING ERRCODE='23514'; END IF;
END; $expected$ THEN RAISE EXCEPTION 'Unknown dispatch predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='fulfillment_validate(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
DECLARE c fulfillment_commands;p fulfillment_proofs;f fulfillments;resource UUID;
BEGIN
 SELECT * INTO STRICT c FROM fulfillment_commands WHERE id=target;
 IF (SELECT count(*) FROM audit_events WHERE resource_type='FULFILLMENT_EFFECT' AND resource_ref=c.id::TEXT AND action='H_'||c.operation AND actor_ref=c.actor_id::TEXT AND outcome='SUCCESS')<>1 THEN RAISE EXCEPTION 'Fulfillment audit incomplete' USING ERRCODE='23514';END IF;
 IF c.operation='PROOF' THEN
  SELECT * INTO STRICT p FROM fulfillment_proofs WHERE id=c.id AND order_id=c.order_id AND scope_id=c.scope_id;
  IF p.owner_id<>c.actor_id OR p.created_at<>c.created_at OR NOT EXISTS(SELECT 1 FROM checkout_orders o WHERE o.id=p.order_id AND o.owner_id=p.owner_id) THEN RAISE EXCEPTION 'Proof ownership mismatch' USING ERRCODE='23514';END IF;
 ELSE
  IF EXISTS(SELECT 1 FROM delivery_admissions WHERE order_id=c.order_id) THEN RAISE EXCEPTION 'Delivery order cannot use pickup handover' USING ERRCODE='23514';END IF;
  SELECT * INTO STRICT f FROM fulfillments WHERE command_id=c.id AND order_id=c.order_id AND scope_id=c.scope_id;
  SELECT * INTO STRICT p FROM fulfillment_proofs WHERE id=f.proof_id AND order_id=f.order_id AND scope_id=f.scope_id;
  IF p.created_at>c.created_at OR p.expires_at<=c.created_at OR p.revision<>(SELECT max(revision) FROM fulfillment_proofs WHERE order_id=c.order_id) OR NOT EXISTS(SELECT 1 FROM users WHERE id=p.owner_id AND security_epoch=p.issued_epoch AND status='ACTIVE') OR
   NOT EXISTS(SELECT 1 FROM operation_readiness r WHERE r.order_id=f.order_id AND r.scope_id=f.scope_id AND r.event_id=f.readiness_event) OR
   NOT EXISTS(SELECT 1 FROM fulfillment_grants g WHERE g.id=c.grant_id AND g.scope_id=c.scope_id AND g.subject_id=c.actor_id AND g.created_at<=c.created_at AND g.valid_until>c.created_at AND (g.revoked_at IS NULL OR g.revoked_at>c.created_at)) THEN RAISE EXCEPTION 'Handover proof/authority mismatch' USING ERRCODE='23514';END IF;
  PERFORM operation_validate_readiness(c.order_id);
  IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id LEFT JOIN fulfillment_issues i ON i.allocation_id=a.id WHERE a.order_id=c.order_id AND src.ingredient_id IS NULL AND (i.allocation_id IS NULL OR i.quantity<>a.quantity OR i.order_id<>a.order_id OR i.scope_id<>a.scope_id)) OR
   EXISTS(SELECT 1 FROM fulfillment_issues i JOIN checkout_stock_allocations a ON a.id=i.allocation_id JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id JOIN inventory_movements m ON m.id=i.movement_id JOIN inventory_effects e ON e.id=m.effect_id WHERE i.order_id=c.order_id AND (a.order_id<>i.order_id OR a.scope_id<>i.scope_id OR m.scope_id<>a.inventory_scope OR e.scope_id<>a.inventory_scope OR src.ingredient_id IS NOT NULL OR m.kind<>'ISSUE' OR m.quantity<>-i.quantity OR m.lot_id<>a.lot_id OR e.kind<>'FINISHED_ISSUED' OR e.actor_id<>c.actor_id OR i.quantity<>a.quantity)) THEN RAISE EXCEPTION 'Finished stock issue incomplete' USING ERRCODE='23514';END IF;
  IF (SELECT count(*) FROM fulfillment_occupancy_publications WHERE effect_id=c.id)<>(SELECT count(DISTINCT resource_id) FROM checkout_resource_allocations WHERE order_id=c.order_id) OR
   EXISTS(SELECT 1 FROM fulfillment_occupancy_publications pub JOIN resource_occupancy_versions v ON v.id=pub.version_id WHERE pub.effect_id=c.id AND (v.resource_id<>pub.resource_id OR v.evidence_ref<>c.id OR NOT EXISTS(SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=c.order_id AND a.resource_id=pub.resource_id))) THEN RAISE EXCEPTION 'Fulfillment occupancy closure incomplete' USING ERRCODE='23514';END IF;
  PERFORM checkout_validate_order(c.order_id);
  FOR resource IN SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=c.order_id LOOP PERFORM checkout_validate_resource(resource);END LOOP;
 END IF;
END;$expected$ THEN RAISE EXCEPTION 'Unknown dispatch predecessor' USING ERRCODE='23514';END IF;
END;$guard$;
ALTER TABLE delivery_admissions ADD CONSTRAINT delivery_admission_order_scope UNIQUE(order_id,scope_id);
CREATE TABLE delivery_dispatch_grants (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES delivery_demo_scopes(scope_id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,operation_grant UUID NOT NULL REFERENCES operation_grants(id) ON DELETE RESTRICT,
 approval_ref UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at AND valid_until<=created_at+interval '30 days')
);
CREATE TABLE delivery_jobs (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,state TEXT NOT NULL CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED')),
 version BIGINT NOT NULL CHECK(version>=1),employee_id UUID REFERENCES resources(id) ON DELETE RESTRICT,
 assignee UUID REFERENCES users(id) ON DELETE RESTRICT,membership_event UUID REFERENCES resource_link_events(id) ON DELETE RESTRICT,issued_epoch BIGINT CHECK(issued_epoch>=0),
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_admissions(order_id,scope_id) ON DELETE RESTRICT,
 CHECK((state='UNASSIGNED' AND num_nonnulls(employee_id,assignee,membership_event,issued_epoch)=0) OR (state IN ('ASSIGNED','CLAIMED') AND num_nonnulls(employee_id,assignee,membership_event,issued_epoch)=4)),UNIQUE(order_id,scope_id)
);
CREATE TABLE delivery_events (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL,order_id UUID NOT NULL,actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 operation TEXT NOT NULL CHECK(operation IN ('ASSIGN','WITHDRAW','CLAIM')),grant_id UUID REFERENCES delivery_dispatch_grants(id) ON DELETE RESTRICT,
 version BIGINT NOT NULL CHECK(version>=1),state TEXT NOT NULL CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED')),
 details JSONB NOT NULL CHECK(jsonb_typeof(details)='object'),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(created_at)),
 CHECK((operation IN ('ASSIGN','WITHDRAW') AND grant_id IS NOT NULL) OR (operation='CLAIM' AND grant_id IS NULL)),
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_jobs(order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(order_id,version),UNIQUE(id,scope_id,actor_id,operation)
);
CREATE TABLE delivery_receipts (
 scope_id UUID NOT NULL,actor_id UUID NOT NULL,operation TEXT NOT NULL,
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 body_mac TEXT NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'),event_id UUID NOT NULL UNIQUE,
 PRIMARY KEY(scope_id,actor_id,operation,key_mac),
 FOREIGN KEY(event_id,scope_id,actor_id,operation) REFERENCES delivery_events(id,scope_id,actor_id,operation) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION delivery_job_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN IF NEW.state<>'ASSIGNED' OR NEW.version<>1 THEN RAISE EXCEPTION 'Delivery begins with explicit assignment' USING ERRCODE='23514';END IF;RETURN NEW;END IF;
 IF TG_OP<>'UPDATE' OR NEW.version<>OLD.version+1 OR (to_jsonb(NEW)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch']) OR NOT
  ((OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state='ASSIGNED') OR (OLD.state IN ('ASSIGNED','CLAIMED') AND NEW.state='UNASSIGNED') OR (OLD.state='ASSIGNED' AND NEW.state='CLAIMED' AND (NEW.employee_id,NEW.assignee,NEW.membership_event,NEW.issued_epoch) IS NOT DISTINCT FROM (OLD.employee_id,OLD.assignee,OLD.membership_event,OLD.issued_epoch))) THEN RAISE EXCEPTION 'Invalid delivery assignment transition' USING ERRCODE='23514';END IF;RETURN NEW;
END;$$;
CREATE TRIGGER delivery_job_root BEFORE INSERT OR UPDATE OR DELETE ON delivery_jobs FOR EACH ROW EXECUTE FUNCTION delivery_job_root();
CREATE TRIGGER delivery_job_no_truncate BEFORE TRUNCATE ON delivery_jobs FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
CREATE FUNCTION delivery_validate_job(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE j delivery_jobs;e delivery_events;
BEGIN
 SELECT * INTO STRICT j FROM delivery_jobs WHERE order_id=target;
 SELECT * INTO STRICT e FROM delivery_events WHERE order_id=target AND version=j.version AND scope_id=j.scope_id;
 IF e.state<>j.state OR (SELECT count(*) FROM delivery_events WHERE order_id=target)<>j.version OR EXISTS(SELECT 1 FROM delivery_events WHERE order_id=target AND version>j.version) OR
 (e.details->>'assignee')::UUID IS DISTINCT FROM j.assignee OR (e.details->>'employee')::UUID IS DISTINCT FROM j.employee_id OR (e.details->>'link')::UUID IS DISTINCT FROM j.membership_event OR (e.details->>'epoch')::BIGINT IS DISTINCT FROM j.issued_epoch THEN RAISE EXCEPTION 'Delivery event/root projection incomplete' USING ERRCODE='23514';END IF;
 IF j.state<>'UNASSIGNED' AND NOT EXISTS(SELECT 1 FROM resource_link_events l JOIN resources r ON r.id=l.resource_id WHERE l.id=j.membership_event AND l.resource_id=j.employee_id AND l.user_id=j.assignee AND l.scope_id=(SELECT resource_scope FROM checkout_scopes WHERE id=j.scope_id) AND l.issued_epoch=j.issued_epoch AND l.state='ACTIVE' AND r.kind='STAFF') THEN RAISE EXCEPTION 'Delivery assigned membership proof missing' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION delivery_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e delivery_events;
BEGIN
 IF TG_TABLE_NAME='delivery_jobs' THEN PERFORM delivery_validate_job(NEW.order_id);RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM delivery_events WHERE id=(CASE TG_TABLE_NAME WHEN 'delivery_events' THEN (to_jsonb(NEW)->>'id')::UUID WHEN 'audit_events' THEN (to_jsonb(NEW)->>'resource_ref')::UUID ELSE (to_jsonb(NEW)->>'event_id')::UUID END);
 IF (SELECT count(*) FROM delivery_receipts WHERE event_id=e.id)<>1 OR (SELECT count(*) FROM audit_events WHERE resource_type='DELIVERY_EFFECT' AND resource_ref=e.id::TEXT AND actor_ref=e.actor_id::TEXT AND action='L_'||e.operation AND outcome='SUCCESS')<>1 THEN RAISE EXCEPTION 'Delivery event receipt audit incomplete' USING ERRCODE='23514';END IF;
 IF e.operation='CLAIM' THEN
  IF e.grant_id IS NOT NULL OR e.actor_id::TEXT IS DISTINCT FROM e.details->>'assignee' OR e.state<>'CLAIMED' THEN RAISE EXCEPTION 'Delivery claim authority mismatch' USING ERRCODE='23514';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM delivery_dispatch_grants g JOIN operation_grants o ON o.id=g.operation_grant WHERE g.id=e.grant_id AND g.scope_id=e.scope_id AND g.subject_id=e.actor_id AND o.subject_id=e.actor_id AND o.scope_id=e.scope_id AND g.created_at<=e.created_at AND g.valid_until>e.created_at AND (g.revoked_at IS NULL OR g.revoked_at>e.created_at)) OR coalesce(length(btrim(e.details->>'reason')),0) NOT BETWEEN 1 AND 500 THEN RAISE EXCEPTION 'Delivery dispatch authority/reason missing' USING ERRCODE='23514';END IF;
  IF e.operation='ASSIGN' AND (e.state<>'ASSIGNED' OR coalesce((e.details->>'eligibleAccounts')::INT,0)<1 OR e.details->>'eligibleAccounts' IS DISTINCT FROM e.details->>'readyAccounts') THEN RAISE EXCEPTION 'Universal staff provisioning coverage required' USING ERRCODE='23514';END IF;
 END IF;
 PERFORM delivery_validate_job(e.order_id);RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['delivery_events','delivery_receipts'] LOOP
  EXECUTE format('CREATE TRIGGER delivery_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER delivery_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['delivery_jobs','delivery_events','delivery_receipts'] LOOP
  EXECUTE format('CREATE CONSTRAINT TRIGGER delivery_complete AFTER INSERT OR UPDATE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION delivery_complete()',t);
 END LOOP;END;$$;
CREATE CONSTRAINT TRIGGER delivery_audit_complete AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.resource_type='DELIVERY_EFFECT') EXECUTE FUNCTION delivery_complete();
CREATE TRIGGER delivery_dispatch_grant_revoke BEFORE UPDATE OR DELETE ON delivery_dispatch_grants FOR EACH ROW EXECUTE FUNCTION payment_revoke_only();
CREATE TRIGGER delivery_dispatch_grant_no_truncate BEFORE TRUNCATE ON delivery_dispatch_grants FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
