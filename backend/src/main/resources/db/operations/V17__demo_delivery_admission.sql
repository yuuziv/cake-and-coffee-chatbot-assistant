-- Synthetic delivery admission only; no live pin/provider, scope, grant or activation seed.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='checkout_validate_order(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
DECLARE o checkout_orders; lot UUID;
BEGIN
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target;
 IF o.item_count<>(SELECT count(*) FROM checkout_order_items WHERE order_id=target) OR
 o.amount_vnd<>(SELECT coalesce(sum(line_vnd),0) FROM checkout_order_items WHERE order_id=target) OR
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
END; $expected$ THEN RAISE EXCEPTION 'Unknown delivery predecessor' USING ERRCODE='23514';END IF;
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
END;$expected$ THEN RAISE EXCEPTION 'Unknown delivery predecessor' USING ERRCODE='23514';END IF;
END;$guard$;
CREATE TABLE delivery_demo_scopes (
 scope_id UUID PRIMARY KEY REFERENCES operation_scopes(scope_id) ON DELETE RESTRICT,
 contract TEXT NOT NULL CHECK(contract='SIMULATED_DELIVERY_1'),shop_ref UUID NOT NULL,
 latitude NUMERIC NOT NULL CHECK(abs(latitude)<=90 AND scale(latitude)<=8),longitude NUMERIC NOT NULL CHECK(abs(longitude)<=180 AND scale(longitude)<=8),
 error_metres NUMERIC NOT NULL CHECK(error_metres BETWEEN 0 AND 100),approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at AND valid_until<=created_at+interval '30 days')
);
CREATE TABLE delivery_admission_commands (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES delivery_demo_scopes(scope_id) ON DELETE RESTRICT,
 actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,operation TEXT NOT NULL CHECK(operation IN ('DESTINATION','QUOTE')),
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 body_mac TEXT NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(scope_id,actor_id,operation,key_mac),UNIQUE(id,scope_id)
);
CREATE TABLE delivery_demo_destinations (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL,owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 label TEXT NOT NULL CHECK(label='SIMULATED-'||id::TEXT),latitude NUMERIC NOT NULL CHECK(abs(latitude)<=90 AND scale(latitude)<=8),longitude NUMERIC NOT NULL CHECK(abs(longitude)<=180 AND scale(longitude)<=8),
 error_metres NUMERIC NOT NULL CHECK(error_metres BETWEEN 0 AND 100),issuer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 grant_id UUID NOT NULL REFERENCES operation_grants(id) ON DELETE RESTRICT,
 FOREIGN KEY(id,scope_id) REFERENCES delivery_admission_commands(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,UNIQUE(id,scope_id)
);
CREATE TABLE delivery_demo_quotes (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL,owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
 cart_id UUID NOT NULL REFERENCES carts(id) ON DELETE RESTRICT,cart_version BIGINT NOT NULL CHECK(cart_version>=0),destination_id UUID NOT NULL,
 lower_metres NUMERIC NOT NULL CHECK(lower_metres>=0),upper_metres NUMERIC NOT NULL CHECK(upper_metres>=lower_metres),
 fee_vnd BIGINT NOT NULL CHECK(fee_vnd IN (0,5000,10000,15000)),snapshot JSONB NOT NULL CHECK(jsonb_typeof(snapshot)='object'),
 created_at TIMESTAMPTZ NOT NULL,expires_at TIMESTAMPTZ NOT NULL CHECK(expires_at=created_at+interval '5 minutes'),
 FOREIGN KEY(id,scope_id) REFERENCES delivery_admission_commands(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(destination_id,scope_id) REFERENCES delivery_demo_destinations(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(id,scope_id)
);
CREATE TABLE delivery_admissions (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,quote_id UUID NOT NULL UNIQUE,fee_vnd BIGINT NOT NULL CHECK(fee_vnd IN (0,5000,10000,15000)),
 snapshot JSONB NOT NULL CHECK(jsonb_typeof(snapshot)='object'),
 FOREIGN KEY(order_id,scope_id) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(quote_id,scope_id) REFERENCES delivery_demo_quotes(id,scope_id) ON DELETE RESTRICT
);
CREATE OR REPLACE FUNCTION checkout_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
END; $$;
CREATE OR REPLACE FUNCTION fulfillment_validate(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
END;$$;
CREATE FUNCTION delivery_admission_validate(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE d delivery_admissions;q delivery_demo_quotes;o checkout_orders;
BEGIN
 SELECT * INTO STRICT d FROM delivery_admissions WHERE order_id=target;
 SELECT * INTO STRICT q FROM delivery_demo_quotes WHERE id=d.quote_id AND scope_id=d.scope_id;
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target AND scope_id=d.scope_id;
 IF q.owner_id<>o.owner_id OR q.cart_id<>o.cart_id OR q.cart_version<>o.cart_version OR q.created_at>o.created_at OR q.expires_at<=o.created_at OR d.fee_vnd<>q.fee_vnd OR d.snapshot<>q.snapshot OR o.consent_snapshot->'delivery' IS DISTINCT FROM d.snapshot THEN RAISE EXCEPTION 'Delivery admission source/consent mismatch' USING ERRCODE='23514';END IF;
 PERFORM checkout_validate_order(target);
END;$$;
CREATE FUNCTION delivery_admission_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c delivery_admission_commands;q delivery_demo_quotes;d delivery_demo_destinations;lo BIGINT;hi BIGINT;
BEGIN
 IF TG_TABLE_NAME='delivery_admissions' THEN PERFORM delivery_admission_validate(NEW.order_id);RETURN NEW;END IF;
 IF TG_TABLE_NAME='delivery_admission_commands' THEN c=NEW;
 ELSIF TG_TABLE_NAME='audit_events' THEN SELECT * INTO STRICT c FROM delivery_admission_commands WHERE id=NEW.resource_ref::UUID;
 ELSE SELECT * INTO STRICT c FROM delivery_admission_commands WHERE id=NEW.id;END IF;
 IF (SELECT count(*) FROM audit_events WHERE resource_type='DELIVERY_ADMISSION_EFFECT' AND resource_ref=c.id::TEXT AND actor_ref=c.actor_id::TEXT AND action='D_'||c.operation AND outcome='SUCCESS')<>1 THEN RAISE EXCEPTION 'Delivery command audit incomplete' USING ERRCODE='23514';END IF;
 IF c.operation='DESTINATION' THEN
  SELECT * INTO STRICT d FROM delivery_demo_destinations WHERE id=c.id AND scope_id=c.scope_id AND issuer_id=c.actor_id;
  IF NOT EXISTS(SELECT 1 FROM operation_grants WHERE id=d.grant_id AND subject_id=d.issuer_id AND scope_id=d.scope_id AND capability='ORDER' AND created_at<=c.created_at AND valid_until>c.created_at AND (revoked_at IS NULL OR revoked_at>c.created_at)) THEN RAISE EXCEPTION 'Destination publication authority missing' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO STRICT q FROM delivery_demo_quotes WHERE id=c.id AND scope_id=c.scope_id AND owner_id=c.actor_id;
  SELECT * INTO STRICT d FROM delivery_demo_destinations WHERE id=q.destination_id AND scope_id=q.scope_id AND owner_id=q.owner_id;
  lo=CASE WHEN q.lower_metres<=2000 THEN 0 WHEN q.lower_metres<=5000 THEN 5000*ceil((q.lower_metres-2000)/1000)::BIGINT ELSE -1 END;
  hi=CASE WHEN q.upper_metres<=2000 THEN 0 WHEN q.upper_metres<=5000 THEN 5000*ceil((q.upper_metres-2000)/1000)::BIGINT ELSE -1 END;
  IF lo<0 OR lo<>hi OR q.fee_vnd<>lo OR q.created_at<>c.created_at OR q.snapshot->>'label' IS DISTINCT FROM d.label OR q.snapshot->>'feeVnd' IS DISTINCT FROM q.fee_vnd::TEXT OR q.snapshot->>'destinationId' IS DISTINCT FROM d.id::TEXT OR q.snapshot->>'contract' IS DISTINCT FROM 'SIMULATED_DELIVERY_1' THEN RAISE EXCEPTION 'Indeterminate/out-of-range or incorrect fee snapshot' USING ERRCODE='23514';END IF;
 END IF;
 RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['delivery_admission_commands','delivery_demo_destinations','delivery_demo_quotes','delivery_admissions'] LOOP
  EXECUTE format('CREATE TRIGGER delivery_admission_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER delivery_admission_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE CONSTRAINT TRIGGER delivery_admission_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION delivery_admission_complete()',t);
 END LOOP;END;$$;
CREATE CONSTRAINT TRIGGER delivery_admission_audit_complete AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.resource_type='DELIVERY_ADMISSION_EFFECT') EXECUTE FUNCTION delivery_admission_complete();
CREATE TRIGGER delivery_scope_revoke BEFORE UPDATE OR DELETE ON delivery_demo_scopes FOR EACH ROW EXECUTE FUNCTION payment_revoke_only();
CREATE TRIGGER delivery_scope_no_truncate BEFORE TRUNCATE ON delivery_demo_scopes FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
