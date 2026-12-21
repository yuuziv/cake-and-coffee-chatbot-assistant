-- H: approved synthetic-only pickup; no people, keys, grants, inventory or activation seeded.
-- Exact prior migration bytes are preserved.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_effects'::regclass AND conname='inventory_effects_kind_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY ((ARRAY['RECEIPT_DRAFTED'::character varying, 'RECEIPT_REVISED'::character varying, 'RECEIPT_POSTED'::character varying, 'RECEIPT_VOIDED'::character varying, 'QC_REVIEWED'::character varying, 'INCIDENT_RECORDED'::character varying, 'SOURCE_CORRECTED'::character varying, 'WORK_USED'::character varying])::text[])))$expected$ AND actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY (ARRAY[('RECEIPT_DRAFTED'::character varying)::text, ('RECEIPT_REVISED'::character varying)::text, ('RECEIPT_POSTED'::character varying)::text, ('RECEIPT_VOIDED'::character varying)::text, ('QC_REVIEWED'::character varying)::text, ('INCIDENT_RECORDED'::character varying)::text, ('SOURCE_CORRECTED'::character varying)::text, ('WORK_USED'::character varying)::text])))$expected$ THEN RAISE EXCEPTION 'Unknown H inventory predecessor' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_kind_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY ((ARRAY['CREDIT'::character varying, 'REVERSAL'::character varying, 'CONSUME'::character varying])::text[])))$expected$ AND actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY (ARRAY[('CREDIT'::character varying)::text, ('REVERSAL'::character varying)::text, ('CONSUME'::character varying)::text])))$expected$ THEN RAISE EXCEPTION 'Unknown H inventory predecessor' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((((kind)::text = 'CREDIT'::text) AND (quantity > (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL)) OR (((kind)::text = 'REVERSAL'::text) AND (quantity < (0)::numeric) AND (original_id IS NOT NULL) AND (approval_id IS NOT NULL)) OR (((kind)::text = 'CONSUME'::text) AND (quantity < (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL))))$expected$ THEN RAISE EXCEPTION 'Unknown H inventory predecessor' USING ERRCODE='23514';END IF;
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
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>(SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='PAID_PENDING_REVIEW')-(SELECT coalesce(sum(c.quantity),0) FROM operation_consumptions c JOIN checkout_stock_allocations used ON used.id=c.allocation_id WHERE used.lot_id=lot) OR b.held<>
   (SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='AWAITING_PAYMENT'))) THEN
   RAISE EXCEPTION 'Checkout held projection mismatch or unowned commitment' USING ERRCODE='23514'; END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id WHERE a.order_id=target AND a.unit_id<>l.unit_id) THEN
 RAISE EXCEPTION 'Checkout lot unit mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations WHERE order_id=target AND (required_until<o.expires_at OR required_until>o.window_until)) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=target AND
  (a.start_at<o.expires_at OR a.end_at>o.window_until OR a.units>r.units)) THEN
 RAISE EXCEPTION 'Checkout allocation outside held planning interval or physical units' USING ERRCODE='23514'; END IF;
END; $expected$ THEN RAISE EXCEPTION 'Unknown H projection predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='checkout_validate_resource(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
DECLARE base checkout_resource_bases; cur UUID; start_time TIMESTAMPTZ; end_time TIMESTAMPTZ; point TIMESTAMPTZ; expected BIGINT; actual BIGINT;
BEGIN
 SELECT * INTO base FROM checkout_resource_bases WHERE resource_id=target;
 IF NOT FOUND THEN RETURN; END IF;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=base.version_id AND resource_id=target AND scope_id=base.resource_scope) THEN
  RAISE EXCEPTION 'Checkout occupancy base binding mismatch' USING ERRCODE='23514'; END IF;
 SELECT version_id INTO STRICT cur FROM resource_occupancy_current WHERE resource_id=target AND scope_id=base.resource_scope;
 IF NOT EXISTS(SELECT 1 FROM checkout_occupancy_publications p JOIN checkout_effects e ON e.id=p.effect_id
   JOIN resource_occupancy_versions v ON v.id=p.version_id
   WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_DISPOSED')
   AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) THEN
  RAISE EXCEPTION 'Checkout occupancy provenance mismatch' USING ERRCODE='23514'; END IF;
 SELECT effective_from,effective_until INTO STRICT start_time,end_time FROM resource_occupancy_versions WHERE id=base.version_id;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=cur AND effective_from=start_time AND effective_until=end_time) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND (a.start_at<start_time OR a.end_at>end_time)) THEN
  RAISE EXCEPTION 'Checkout occupancy coverage mismatch' USING ERRCODE='23514'; END IF;
 FOR point IN
  SELECT start_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT end_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT a.start_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW')
  UNION SELECT a.end_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW')
 LOOP
  SELECT coalesce(sum(units),0) INTO expected FROM resource_occupancy_segments WHERE version_id=base.version_id AND start_at<=point AND end_at>point;
  SELECT expected+coalesce(sum(a.units),0) INTO expected FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND a.start_at<=point AND a.end_at>point;
  SELECT coalesce(sum(units),0) INTO actual FROM resource_occupancy_segments WHERE version_id=cur AND start_at<=point AND end_at>point;
  IF actual<>expected THEN RAISE EXCEPTION 'Checkout occupancy projection mismatch' USING ERRCODE='23514'; END IF;
 END LOOP;
 -- A qualification publication cannot silently remove a skill required by an unreleased booking.
 IF EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(
    SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID
     AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at)) THEN
  RAISE EXCEPTION 'Checkout required skill no longer covers booking' USING ERRCODE='23514'; END IF;
END; $expected$ THEN RAISE EXCEPTION 'Unknown H projection predecessor' USING ERRCODE='23514';END IF;
END;$guard$;
ALTER TABLE inventory_effects DROP CONSTRAINT inventory_effects_kind_check;
ALTER TABLE inventory_effects ADD CONSTRAINT inventory_effects_kind_check CHECK(kind IN ('RECEIPT_DRAFTED','RECEIPT_REVISED','RECEIPT_POSTED','RECEIPT_VOIDED','QC_REVIEWED','INCIDENT_RECORDED','SOURCE_CORRECTED','WORK_USED','FINISHED_ISSUED'));
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_kind_check;
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_check;
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_kind_check CHECK(kind IN ('CREDIT','REVERSAL','CONSUME','ISSUE'));
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_check CHECK(
 (kind='CREDIT' AND quantity>0 AND original_id IS NULL AND approval_id IS NULL) OR
 (kind='REVERSAL' AND quantity<0 AND original_id IS NOT NULL AND approval_id IS NOT NULL) OR
 (kind IN ('CONSUME','ISSUE') AND quantity<0 AND original_id IS NULL AND approval_id IS NULL));
CREATE TABLE fulfillment_grants (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES operation_scopes(scope_id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,employee_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 membership_event UUID NOT NULL REFERENCES resource_link_events(id) ON DELETE RESTRICT,issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
 approval_ref UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at AND valid_until<=created_at+interval '30 days')
);
CREATE TABLE fulfillment_commands (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL,order_id UUID NOT NULL,actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 operation TEXT NOT NULL CHECK(operation IN ('PROOF','HANDOVER')),grant_id UUID REFERENCES fulfillment_grants(id) ON DELETE RESTRICT,
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 body_mac TEXT NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(created_at)),
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_releases(order_id,scope_id) ON DELETE RESTRICT,
 CHECK((operation='PROOF' AND grant_id IS NULL) OR (operation='HANDOVER' AND grant_id IS NOT NULL)),
 UNIQUE(scope_id,actor_id,operation,key_mac),UNIQUE(id,order_id,scope_id)
);
CREATE TABLE fulfillment_proofs (
 id UUID PRIMARY KEY,order_id UUID NOT NULL,scope_id UUID NOT NULL,owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),revision INT NOT NULL CHECK(revision BETWEEN 1 AND 100),
 token_check TEXT NOT NULL CHECK(token_check ~ '^[a-f0-9]{128}$'),created_at TIMESTAMPTZ NOT NULL,expires_at TIMESTAMPTZ NOT NULL,
 CHECK(isfinite(created_at) AND isfinite(expires_at) AND expires_at=created_at+interval '10 minutes'),
 FOREIGN KEY(id,order_id,scope_id) REFERENCES fulfillment_commands(id,order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(order_id,revision),UNIQUE(id,order_id,scope_id)
);
CREATE TABLE fulfillments (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,command_id UUID NOT NULL UNIQUE,proof_id UUID NOT NULL UNIQUE,
 readiness_event UUID NOT NULL REFERENCES operation_events(id) ON DELETE RESTRICT,
 FOREIGN KEY(command_id,order_id,scope_id) REFERENCES fulfillment_commands(id,order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(proof_id,order_id,scope_id) REFERENCES fulfillment_proofs(id,order_id,scope_id) ON DELETE RESTRICT,
 UNIQUE(order_id,scope_id)
);
CREATE TABLE fulfillment_issues (
 allocation_id UUID PRIMARY KEY REFERENCES checkout_stock_allocations(id) ON DELETE RESTRICT,order_id UUID NOT NULL,scope_id UUID NOT NULL,
 quantity NUMERIC NOT NULL CHECK(quantity>0 AND scale(quantity)<=6),movement_id UUID NOT NULL UNIQUE REFERENCES inventory_movements(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(order_id,scope_id) REFERENCES fulfillments(order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE fulfillment_occupancy_publications (
 version_id UUID PRIMARY KEY REFERENCES resource_occupancy_versions(id) ON DELETE RESTRICT,resource_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 effect_id UUID NOT NULL REFERENCES fulfillment_commands(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,UNIQUE(resource_id,effect_id)
);
CREATE OR REPLACE FUNCTION checkout_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
END; $$;
CREATE OR REPLACE FUNCTION checkout_validate_resource(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE base checkout_resource_bases; cur UUID; start_time TIMESTAMPTZ; end_time TIMESTAMPTZ; point TIMESTAMPTZ; expected BIGINT; actual BIGINT;
BEGIN
 SELECT * INTO base FROM checkout_resource_bases WHERE resource_id=target;
 IF NOT FOUND THEN RETURN; END IF;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=base.version_id AND resource_id=target AND scope_id=base.resource_scope) THEN
  RAISE EXCEPTION 'Checkout occupancy base binding mismatch' USING ERRCODE='23514'; END IF;
 SELECT version_id INTO STRICT cur FROM resource_occupancy_current WHERE resource_id=target AND scope_id=base.resource_scope;
 IF NOT EXISTS(SELECT 1 FROM checkout_occupancy_publications p JOIN checkout_effects e ON e.id=p.effect_id
   JOIN resource_occupancy_versions v ON v.id=p.version_id
   WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_DISPOSED')
   AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) AND NOT EXISTS(SELECT 1 FROM fulfillment_occupancy_publications p JOIN fulfillment_commands e ON e.id=p.effect_id JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.operation='HANDOVER' AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) THEN
  RAISE EXCEPTION 'Checkout occupancy provenance mismatch' USING ERRCODE='23514'; END IF;
 SELECT effective_from,effective_until INTO STRICT start_time,end_time FROM resource_occupancy_versions WHERE id=base.version_id;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=cur AND effective_from=start_time AND effective_until=end_time) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND (a.start_at<start_time OR a.end_at>end_time)) THEN
  RAISE EXCEPTION 'Checkout occupancy coverage mismatch' USING ERRCODE='23514'; END IF;
 FOR point IN
  SELECT start_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT end_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT a.start_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id)
  UNION SELECT a.end_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id)
 LOOP
  SELECT coalesce(sum(units),0) INTO expected FROM resource_occupancy_segments WHERE version_id=base.version_id AND start_at<=point AND end_at>point;
  SELECT expected+coalesce(sum(a.units),0) INTO expected FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND a.start_at<=point AND a.end_at>point;
  SELECT coalesce(sum(units),0) INTO actual FROM resource_occupancy_segments WHERE version_id=cur AND start_at<=point AND end_at>point;
  IF actual<>expected THEN RAISE EXCEPTION 'Checkout occupancy projection mismatch' USING ERRCODE='23514'; END IF;
 END LOOP;
 -- A qualification publication cannot silently remove a skill required by an unreleased booking.
 IF EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(
    SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID
     AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at)) THEN
  RAISE EXCEPTION 'Checkout required skill no longer covers booking' USING ERRCODE='23514'; END IF;
END; $$;
CREATE FUNCTION fulfillment_validate(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
END;$$;
CREATE FUNCTION fulfillment_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID;
BEGIN
 IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
 ELSIF TG_TABLE_NAME='fulfillment_commands' THEN target=NEW.id;
 ELSIF TG_TABLE_NAME='fulfillment_proofs' THEN target=NEW.id;
 ELSIF TG_TABLE_NAME='fulfillments' THEN target=NEW.command_id;
 ELSIF TG_TABLE_NAME='fulfillment_issues' THEN SELECT command_id INTO STRICT target FROM fulfillments WHERE order_id=NEW.order_id;
 ELSIF TG_TABLE_NAME='fulfillment_occupancy_publications' THEN target=NEW.effect_id;
 ELSIF TG_TABLE_NAME='inventory_effects' THEN SELECT f.command_id INTO STRICT target FROM fulfillment_issues i JOIN inventory_movements m ON m.id=i.movement_id JOIN fulfillments f ON f.order_id=i.order_id WHERE m.effect_id=NEW.id;
 ELSE SELECT f.command_id INTO STRICT target FROM fulfillment_issues i JOIN fulfillments f ON f.order_id=i.order_id WHERE i.movement_id=NEW.id;END IF;
 PERFORM fulfillment_validate(target);RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['fulfillment_commands','fulfillment_proofs','fulfillments','fulfillment_issues','fulfillment_occupancy_publications'] LOOP
  EXECUTE format('CREATE TRIGGER fulfillment_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER fulfillment_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE CONSTRAINT TRIGGER fulfillment_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION fulfillment_complete()',t);
 END LOOP;END;$$;
CREATE CONSTRAINT TRIGGER fulfillment_movement_complete AFTER INSERT ON inventory_movements DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='ISSUE') EXECUTE FUNCTION fulfillment_complete();
CREATE CONSTRAINT TRIGGER fulfillment_effect_complete AFTER INSERT ON inventory_effects DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='FINISHED_ISSUED') EXECUTE FUNCTION fulfillment_complete();
CREATE CONSTRAINT TRIGGER fulfillment_audit_complete AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.resource_type='FULFILLMENT_EFFECT') EXECUTE FUNCTION fulfillment_complete();
CREATE FUNCTION fulfillment_proof_entry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF EXISTS(SELECT 1 FROM fulfillments WHERE order_id=NEW.order_id) THEN RAISE EXCEPTION 'Completed order cannot issue a new proof' USING ERRCODE='23514';END IF;RETURN NEW;END;$$;
CREATE TRIGGER fulfillment_proof_entry BEFORE INSERT ON fulfillment_proofs FOR EACH ROW EXECUTE FUNCTION fulfillment_proof_entry();
CREATE TRIGGER fulfillment_grant_revoke BEFORE UPDATE OR DELETE ON fulfillment_grants FOR EACH ROW EXECUTE FUNCTION payment_revoke_only();
CREATE TRIGGER fulfillment_grant_no_truncate BEFORE TRUNCATE ON fulfillment_grants FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
