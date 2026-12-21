-- L2 approved synthetic collection/outcome only. No grants/people/scope/stock/activation seeded.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_effects'::regclass AND conname='inventory_effects_kind_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY ((ARRAY['RECEIPT_DRAFTED'::character varying, 'RECEIPT_REVISED'::character varying, 'RECEIPT_POSTED'::character varying, 'RECEIPT_VOIDED'::character varying, 'QC_REVIEWED'::character varying, 'INCIDENT_RECORDED'::character varying, 'SOURCE_CORRECTED'::character varying, 'WORK_USED'::character varying, 'FINISHED_ISSUED'::character varying])::text[])))$expected$ AND actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY (ARRAY[('RECEIPT_DRAFTED'::character varying)::text, ('RECEIPT_REVISED'::character varying)::text, ('RECEIPT_POSTED'::character varying)::text, ('RECEIPT_VOIDED'::character varying)::text, ('QC_REVIEWED'::character varying)::text, ('INCIDENT_RECORDED'::character varying)::text, ('SOURCE_CORRECTED'::character varying)::text, ('WORK_USED'::character varying)::text, ('FINISHED_ISSUED'::character varying)::text])))$expected$ THEN RAISE EXCEPTION 'Unknown delivery issue predecessor' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_kind_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY ((ARRAY['CREDIT'::character varying, 'REVERSAL'::character varying, 'CONSUME'::character varying, 'ISSUE'::character varying])::text[])))$expected$ AND actual IS DISTINCT FROM $expected$CHECK (((kind)::text = ANY (ARRAY[('CREDIT'::character varying)::text, ('REVERSAL'::character varying)::text, ('CONSUME'::character varying)::text, ('ISSUE'::character varying)::text])))$expected$ THEN RAISE EXCEPTION 'Unknown delivery issue predecessor' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_check';
 IF actual IS DISTINCT FROM $expected$CHECK (((((kind)::text = 'CREDIT'::text) AND (quantity > (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL)) OR (((kind)::text = 'REVERSAL'::text) AND (quantity < (0)::numeric) AND (original_id IS NOT NULL) AND (approval_id IS NOT NULL)) OR (((kind)::text = ANY ((ARRAY['CONSUME'::character varying, 'ISSUE'::character varying])::text[])) AND (quantity < (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL))))$expected$ AND actual IS DISTINCT FROM $expected$CHECK (((((kind)::text = 'CREDIT'::text) AND (quantity > (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL)) OR (((kind)::text = 'REVERSAL'::text) AND (quantity < (0)::numeric) AND (original_id IS NOT NULL) AND (approval_id IS NOT NULL)) OR (((kind)::text = ANY (ARRAY[('CONSUME'::character varying)::text, ('ISSUE'::character varying)::text])) AND (quantity < (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL))))$expected$ THEN RAISE EXCEPTION 'Unknown delivery issue predecessor' USING ERRCODE='23514';END IF;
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
END; $expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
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
END; $expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='fulfillment_proof_entry()'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
BEGIN IF EXISTS(SELECT 1 FROM fulfillments WHERE order_id=NEW.order_id) THEN RAISE EXCEPTION 'Completed order cannot issue a new proof' USING ERRCODE='23514';END IF;RETURN NEW;END;$expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='delivery_job_root()'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
BEGIN
 IF TG_OP='INSERT' THEN IF NEW.state<>'ASSIGNED' OR NEW.version<>1 THEN RAISE EXCEPTION 'Delivery begins with explicit assignment' USING ERRCODE='23514';END IF;RETURN NEW;END IF;
 IF TG_OP<>'UPDATE' OR NEW.version<>OLD.version+1 OR (to_jsonb(NEW)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch']) OR NOT
  ((OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state='ASSIGNED') OR (OLD.state IN ('ASSIGNED','CLAIMED') AND NEW.state='UNASSIGNED') OR (OLD.state='ASSIGNED' AND NEW.state='CLAIMED' AND (NEW.employee_id,NEW.assignee,NEW.membership_event,NEW.issued_epoch) IS NOT DISTINCT FROM (OLD.employee_id,OLD.assignee,OLD.membership_event,OLD.issued_epoch))) THEN RAISE EXCEPTION 'Invalid delivery assignment transition' USING ERRCODE='23514';END IF;RETURN NEW;
END;$expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='delivery_validate_job(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
DECLARE j delivery_jobs;e delivery_events;
BEGIN
 SELECT * INTO STRICT j FROM delivery_jobs WHERE order_id=target;
 SELECT * INTO STRICT e FROM delivery_events WHERE order_id=target AND version=j.version AND scope_id=j.scope_id;
 IF e.state<>j.state OR (SELECT count(*) FROM delivery_events WHERE order_id=target)<>j.version OR EXISTS(SELECT 1 FROM delivery_events WHERE order_id=target AND version>j.version) OR
 (e.details->>'assignee')::UUID IS DISTINCT FROM j.assignee OR (e.details->>'employee')::UUID IS DISTINCT FROM j.employee_id OR (e.details->>'link')::UUID IS DISTINCT FROM j.membership_event OR (e.details->>'epoch')::BIGINT IS DISTINCT FROM j.issued_epoch THEN RAISE EXCEPTION 'Delivery event/root projection incomplete' USING ERRCODE='23514';END IF;
 IF j.state<>'UNASSIGNED' AND NOT EXISTS(SELECT 1 FROM resource_link_events l JOIN resources r ON r.id=l.resource_id WHERE l.id=j.membership_event AND l.resource_id=j.employee_id AND l.user_id=j.assignee AND l.scope_id=(SELECT resource_scope FROM checkout_scopes WHERE id=j.scope_id) AND l.issued_epoch=j.issued_epoch AND l.state='ACTIVE' AND r.kind='STAFF') THEN RAISE EXCEPTION 'Delivery assigned membership proof missing' USING ERRCODE='23514';END IF;
END;$expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='delivery_complete()'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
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
END;$expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='operation_unresolved_resource(uuid,timestamp with time zone)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
 SELECT EXISTS(SELECT 1 FROM operation_tasks t JOIN checkout_resource_allocations a ON a.order_id=t.order_id AND a.job_ref=t.job_ref WHERE t.physical_open AND t.scheduled_until<=as_of AND a.resource_id=resource AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id));
$expected$ THEN RAISE EXCEPTION 'Unknown delivery outcome predecessor' USING ERRCODE='23514';END IF;
END;$guard$;
ALTER TABLE inventory_effects DROP CONSTRAINT inventory_effects_kind_check;
ALTER TABLE inventory_effects ADD CONSTRAINT inventory_effects_kind_check CHECK(kind IN ('RECEIPT_DRAFTED','RECEIPT_REVISED','RECEIPT_POSTED','RECEIPT_VOIDED','QC_REVIEWED','INCIDENT_RECORDED','SOURCE_CORRECTED','WORK_USED','FINISHED_ISSUED','DELIVERY_ISSUED'));
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_kind_check;
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_check;
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_kind_check CHECK(kind IN ('CREDIT','REVERSAL','CONSUME','ISSUE','L_ISSUE'));
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_check CHECK(
 (kind='CREDIT' AND quantity>0 AND original_id IS NULL AND approval_id IS NULL) OR
 (kind='REVERSAL' AND quantity<0 AND original_id IS NOT NULL AND approval_id IS NOT NULL) OR
 (kind IN ('CONSUME','ISSUE','L_ISSUE') AND quantity<0 AND original_id IS NULL AND approval_id IS NULL));
ALTER TABLE delivery_jobs DROP CONSTRAINT delivery_jobs_state_check;
ALTER TABLE delivery_jobs DROP CONSTRAINT delivery_jobs_check;
ALTER TABLE delivery_jobs ADD CONSTRAINT delivery_jobs_state_check CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED','COLLECTED','IN_TRANSIT','DELIVERED','FAILED'));
ALTER TABLE delivery_jobs ADD CONSTRAINT delivery_jobs_check CHECK((state='UNASSIGNED' AND num_nonnulls(employee_id,assignee,membership_event,issued_epoch)=0) OR (state<>'UNASSIGNED' AND num_nonnulls(employee_id,assignee,membership_event,issued_epoch)=4));
ALTER TABLE delivery_jobs ADD COLUMN collected_at TIMESTAMPTZ CHECK(collected_at IS NULL OR isfinite(collected_at));
ALTER TABLE delivery_jobs ADD COLUMN delivered_at TIMESTAMPTZ CHECK(delivered_at IS NULL OR isfinite(delivered_at));
ALTER TABLE delivery_jobs ADD COLUMN physical_open BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE delivery_jobs ADD CONSTRAINT delivery_physical_times CHECK(
 (collected_at IS NULL AND delivered_at IS NULL AND NOT physical_open AND state IN ('UNASSIGNED','ASSIGNED','CLAIMED','FAILED')) OR
 (collected_at IS NOT NULL AND physical_open AND delivered_at IS NULL AND state IN ('COLLECTED','IN_TRANSIT','FAILED')) OR
 (collected_at IS NOT NULL AND NOT physical_open AND delivered_at IS NOT NULL AND delivered_at>=collected_at AND state='DELIVERED'));
ALTER TABLE delivery_events DROP CONSTRAINT delivery_events_operation_check;
ALTER TABLE delivery_events DROP CONSTRAINT delivery_events_state_check;
ALTER TABLE delivery_events DROP CONSTRAINT delivery_events_check;
ALTER TABLE delivery_events ADD CONSTRAINT delivery_events_operation_check CHECK(operation IN ('ASSIGN','WITHDRAW','CLAIM','COLLECT','TRANSIT','DELIVER','FAIL','INCIDENT'));
ALTER TABLE delivery_events ADD CONSTRAINT delivery_events_state_check CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED','COLLECTED','IN_TRANSIT','DELIVERED','FAILED'));
ALTER TABLE delivery_events ADD CONSTRAINT delivery_events_check CHECK((operation IN ('ASSIGN','WITHDRAW') AND grant_id IS NOT NULL) OR (operation IN ('CLAIM','COLLECT','TRANSIT','DELIVER','FAIL','INCIDENT') AND grant_id IS NULL));
CREATE TABLE delivery_collections (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,event_id UUID NOT NULL UNIQUE REFERENCES delivery_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 collected_at TIMESTAMPTZ NOT NULL CHECK(isfinite(collected_at)),readiness_event UUID NOT NULL REFERENCES operation_events(id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_jobs(order_id,scope_id) ON DELETE RESTRICT,UNIQUE(order_id,scope_id)
);
CREATE TABLE delivery_issues (
 allocation_id UUID PRIMARY KEY REFERENCES checkout_stock_allocations(id) ON DELETE RESTRICT,order_id UUID NOT NULL,scope_id UUID NOT NULL,
 quantity NUMERIC NOT NULL CHECK(quantity>0 AND scale(quantity)<=6),movement_id UUID NOT NULL UNIQUE REFERENCES inventory_movements(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_collections(order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE delivery_occupancy_publications (
 version_id UUID PRIMARY KEY REFERENCES resource_occupancy_versions(id) ON DELETE RESTRICT,resource_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 effect_id UUID NOT NULL REFERENCES delivery_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,UNIQUE(resource_id,effect_id)
);
CREATE TABLE delivery_completions (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,proof_id UUID NOT NULL UNIQUE,event_id UUID NOT NULL UNIQUE REFERENCES delivery_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_collections(order_id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(proof_id,order_id,scope_id) REFERENCES fulfillment_proofs(id,order_id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE delivery_incidents (
 id UUID PRIMARY KEY,order_id UUID NOT NULL,scope_id UUID NOT NULL,event_id UUID NOT NULL REFERENCES delivery_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 kind TEXT NOT NULL CHECK(kind IN ('FAILED','DAMAGED','ADDRESS_PROBLEM','RECIPIENT_UNAVAILABLE','UNKNOWN')),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 1 AND 500),
 FOREIGN KEY(order_id,scope_id) REFERENCES delivery_jobs(order_id,scope_id) ON DELETE RESTRICT,UNIQUE(event_id)
);
CREATE TABLE physical_staff_uses (
 id UUID PRIMARY KEY,employee_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 work_task UUID UNIQUE REFERENCES operation_tasks(id) ON DELETE RESTRICT,delivery_order UUID UNIQUE REFERENCES delivery_jobs(order_id) ON DELETE RESTRICT,
 opened_at TIMESTAMPTZ NOT NULL CHECK(isfinite(opened_at)),closed_at TIMESTAMPTZ,
 CHECK(num_nonnulls(work_task,delivery_order)=1),CHECK(closed_at IS NULL OR (isfinite(closed_at) AND closed_at>=opened_at))
);
CREATE UNIQUE INDEX physical_staff_one_open_use ON physical_staff_uses(employee_id) WHERE closed_at IS NULL;
INSERT INTO physical_staff_uses SELECT gen_random_uuid(),employee_id,id,NULL,started_at,CASE WHEN physical_open THEN NULL ELSE finished_at END FROM operation_tasks WHERE started_at IS NOT NULL;
CREATE FUNCTION physical_staff_close_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF TG_OP<>'UPDATE' OR OLD.closed_at IS NOT NULL OR NEW.closed_at IS NULL OR (to_jsonb(NEW)-'closed_at') IS DISTINCT FROM (to_jsonb(OLD)-'closed_at') THEN RAISE EXCEPTION 'Physical use is retained and closes once with actual proof' USING ERRCODE='23514';END IF;RETURN NEW;END;$$;
CREATE TRIGGER physical_staff_close_only BEFORE UPDATE OR DELETE ON physical_staff_uses FOR EACH ROW EXECUTE FUNCTION physical_staff_close_only();
CREATE TRIGGER physical_staff_no_truncate BEFORE TRUNCATE ON physical_staff_uses FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
CREATE FUNCTION physical_staff_sync() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE row JSONB:=to_jsonb(NEW);prior JSONB:=to_jsonb(OLD);target UUID;work UUID;delivery UUID;opened TIMESTAMPTZ;closed TIMESTAMPTZ;affected INT;
BEGIN
 IF TG_TABLE_NAME='operation_tasks' THEN work=(row->>'id')::UUID;opened=(row->>'started_at')::TIMESTAMPTZ;closed=(row->>'finished_at')::TIMESTAMPTZ;
 ELSE delivery=(row->>'order_id')::UUID;opened=(row->>'collected_at')::TIMESTAMPTZ;closed=(row->>'delivered_at')::TIMESTAMPTZ;END IF;
 IF (row->>'physical_open')::BOOLEAN AND NOT coalesce((prior->>'physical_open')::BOOLEAN,false) THEN
  INSERT INTO physical_staff_uses VALUES(gen_random_uuid(),(row->>'employee_id')::UUID,work,delivery,opened,NULL);
 ELSIF NOT (row->>'physical_open')::BOOLEAN AND coalesce((prior->>'physical_open')::BOOLEAN,false) THEN
  UPDATE physical_staff_uses SET closed_at=closed WHERE (work IS NOT NULL AND work_task=work OR delivery IS NOT NULL AND delivery_order=delivery) AND closed_at IS NULL;
  GET DIAGNOSTICS affected=ROW_COUNT;IF affected<>1 THEN RAISE EXCEPTION 'Physical source use missing' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END;$$;
CREATE TRIGGER physical_staff_work_sync AFTER INSERT OR UPDATE ON operation_tasks FOR EACH ROW EXECUTE FUNCTION physical_staff_sync();
CREATE TRIGGER physical_staff_delivery_sync AFTER INSERT OR UPDATE ON delivery_jobs FOR EACH ROW EXECUTE FUNCTION physical_staff_sync();
CREATE FUNCTION physical_staff_validate(work UUID,delivery UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t operation_tasks;j delivery_jobs;u physical_staff_uses;
BEGIN
 IF work IS NOT NULL THEN
  SELECT * INTO STRICT t FROM operation_tasks WHERE id=work;
  IF t.started_at IS NULL THEN IF EXISTS(SELECT 1 FROM physical_staff_uses WHERE work_task=work) THEN RAISE EXCEPTION 'Unstarted work cannot hold physical use' USING ERRCODE='23514';END IF;RETURN;END IF;
  SELECT * INTO STRICT u FROM physical_staff_uses WHERE work_task=work;
  IF u.employee_id<>t.employee_id OR u.opened_at<>t.started_at OR (u.closed_at IS NULL) IS DISTINCT FROM t.physical_open OR (NOT t.physical_open AND u.closed_at IS DISTINCT FROM t.finished_at) THEN RAISE EXCEPTION 'Work physical-use projection mismatch' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO STRICT j FROM delivery_jobs WHERE order_id=delivery;
  IF j.collected_at IS NULL THEN IF EXISTS(SELECT 1 FROM physical_staff_uses WHERE delivery_order=delivery) THEN RAISE EXCEPTION 'Uncollected delivery cannot hold physical use' USING ERRCODE='23514';END IF;RETURN;END IF;
  SELECT * INTO STRICT u FROM physical_staff_uses WHERE delivery_order=delivery;
  IF u.employee_id<>j.employee_id OR u.opened_at<>j.collected_at OR (u.closed_at IS NULL) IS DISTINCT FROM j.physical_open OR (NOT j.physical_open AND u.closed_at IS DISTINCT FROM j.delivered_at) THEN RAISE EXCEPTION 'Delivery physical-use projection mismatch' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM resources WHERE id=u.employee_id AND kind='STAFF') THEN RAISE EXCEPTION 'Physical employee must be STAFF' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION physical_staff_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='physical_staff_uses' THEN PERFORM physical_staff_validate(NEW.work_task,NEW.delivery_order);
 ELSIF TG_TABLE_NAME='operation_tasks' THEN PERFORM physical_staff_validate((to_jsonb(NEW)->>'id')::UUID,NULL);
 ELSE PERFORM physical_staff_validate(NULL,(to_jsonb(NEW)->>'order_id')::UUID);END IF;RETURN NEW;
END;$$;
CREATE CONSTRAINT TRIGGER physical_staff_complete AFTER INSERT OR UPDATE ON physical_staff_uses DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION physical_staff_complete();
CREATE CONSTRAINT TRIGGER physical_staff_work_complete AFTER INSERT OR UPDATE ON operation_tasks DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION physical_staff_complete();
CREATE CONSTRAINT TRIGGER physical_staff_delivery_complete AFTER INSERT OR UPDATE ON delivery_jobs DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION physical_staff_complete();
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
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>(SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='PAID_PENDING_REVIEW')-(SELECT coalesce(sum(c.quantity),0) FROM operation_consumptions c JOIN checkout_stock_allocations used ON used.id=c.allocation_id WHERE used.lot_id=lot)-(SELECT coalesce(sum(i.quantity),0) FROM fulfillment_issues i JOIN checkout_stock_allocations issued ON issued.id=i.allocation_id WHERE issued.lot_id=lot)-(SELECT coalesce(sum(i.quantity),0) FROM delivery_issues i JOIN checkout_stock_allocations issued ON issued.id=i.allocation_id WHERE issued.lot_id=lot) OR b.held<>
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
   AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) AND NOT EXISTS(SELECT 1 FROM fulfillment_occupancy_publications p JOIN fulfillment_commands e ON e.id=p.effect_id JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.operation='HANDOVER' AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) AND NOT EXISTS(SELECT 1 FROM delivery_occupancy_publications p JOIN delivery_events e ON e.id=p.effect_id JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.operation='COLLECT' AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) THEN
  RAISE EXCEPTION 'Checkout occupancy provenance mismatch' USING ERRCODE='23514'; END IF;
 SELECT effective_from,effective_until INTO STRICT start_time,end_time FROM resource_occupancy_versions WHERE id=base.version_id;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=cur AND effective_from=start_time AND effective_until=end_time) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND (a.start_at<start_time OR a.end_at>end_time)) THEN
  RAISE EXCEPTION 'Checkout occupancy coverage mismatch' USING ERRCODE='23514'; END IF;
 FOR point IN
  SELECT start_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT end_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT a.start_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id)
  UNION SELECT a.end_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id)
 LOOP
  SELECT coalesce(sum(units),0) INTO expected FROM resource_occupancy_segments WHERE version_id=base.version_id AND start_at<=point AND end_at>point;
  SELECT expected+coalesce(sum(a.units),0) INTO expected FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND a.start_at<=point AND a.end_at>point;
  SELECT coalesce(sum(units),0) INTO actual FROM resource_occupancy_segments WHERE version_id=cur AND start_at<=point AND end_at>point;
  IF actual<>expected THEN RAISE EXCEPTION 'Checkout occupancy projection mismatch' USING ERRCODE='23514'; END IF;
 END LOOP;
 -- A qualification publication cannot silently remove a skill required by an unreleased booking.
 IF EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND NOT EXISTS(
    SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID
     AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at)) THEN
  RAISE EXCEPTION 'Checkout required skill no longer covers booking' USING ERRCODE='23514'; END IF;
END; $$;
CREATE OR REPLACE FUNCTION operation_unresolved_resource(resource UUID,as_of TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
SELECT EXISTS(SELECT 1 FROM operation_tasks t JOIN checkout_resource_allocations a ON a.order_id=t.order_id AND a.job_ref=t.job_ref WHERE t.physical_open AND t.scheduled_until<=as_of AND a.resource_id=resource AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id)) OR EXISTS(SELECT 1 FROM delivery_jobs j WHERE j.employee_id=resource AND j.physical_open AND j.collected_at<=as_of);
$$;
CREATE OR REPLACE FUNCTION fulfillment_proof_entry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF EXISTS(SELECT 1 FROM fulfillments WHERE order_id=NEW.order_id) OR EXISTS(SELECT 1 FROM delivery_completions WHERE order_id=NEW.order_id) THEN RAISE EXCEPTION 'Completed order cannot issue new recipient proof' USING ERRCODE='23514';END IF;RETURN NEW;END;$$;
CREATE OR REPLACE FUNCTION delivery_job_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN IF NEW.state<>'ASSIGNED' OR NEW.version<>1 OR NEW.collected_at IS NOT NULL OR NEW.physical_open THEN RAISE EXCEPTION 'Delivery begins explicitly assigned' USING ERRCODE='23514';END IF;RETURN NEW;END IF;
 IF TG_OP<>'UPDATE' OR NEW.version<>OLD.version+1 OR (to_jsonb(NEW)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch','collected_at','delivered_at','physical_open']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version','employee_id','assignee','membership_event','issued_epoch','collected_at','delivered_at','physical_open']) THEN RAISE EXCEPTION 'Delivery identity/revision immutable' USING ERRCODE='23514';END IF;
 IF OLD.collected_at IS NULL AND OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') THEN
  IF NOT ((NEW.state='ASSIGNED') OR (OLD.state IN ('ASSIGNED','CLAIMED') AND NEW.state='UNASSIGNED') OR (OLD.state='ASSIGNED' AND NEW.state='CLAIMED' AND (NEW.employee_id,NEW.assignee,NEW.membership_event,NEW.issued_epoch) IS NOT DISTINCT FROM (OLD.employee_id,OLD.assignee,OLD.membership_event,OLD.issued_epoch))) OR (NEW.collected_at,NEW.delivered_at,NEW.physical_open) IS DISTINCT FROM (OLD.collected_at,OLD.delivered_at,OLD.physical_open) THEN RAISE EXCEPTION 'Invalid delivery assignment transition' USING ERRCODE='23514';END IF;RETURN NEW;
 END IF;
 IF (NEW.employee_id,NEW.assignee,NEW.membership_event,NEW.issued_epoch) IS DISTINCT FROM (OLD.employee_id,OLD.assignee,OLD.membership_event,OLD.issued_epoch) THEN RAISE EXCEPTION 'Physical custody cannot be reassigned implicitly' USING ERRCODE='23514';END IF;
 IF OLD.state='CLAIMED' AND NEW.state='COLLECTED' AND NEW.collected_at IS NOT NULL AND NEW.physical_open AND NEW.delivered_at IS NULL THEN RETURN NEW;END IF;
 IF OLD.state='COLLECTED' AND NEW.state='IN_TRANSIT' AND (NEW.collected_at,NEW.delivered_at,NEW.physical_open) IS NOT DISTINCT FROM (OLD.collected_at,OLD.delivered_at,OLD.physical_open) THEN RETURN NEW;END IF;
 IF OLD.state='IN_TRANSIT' AND NEW.state='DELIVERED' AND NEW.collected_at=OLD.collected_at AND NEW.delivered_at>=NEW.collected_at AND NOT NEW.physical_open THEN RETURN NEW;END IF;
 IF ((OLD.state IN ('ASSIGNED','CLAIMED','COLLECTED','IN_TRANSIT') AND NEW.state='FAILED') OR (OLD.state<>'UNASSIGNED' AND NEW.state=OLD.state)) AND (NEW.collected_at,NEW.delivered_at,NEW.physical_open) IS NOT DISTINCT FROM (OLD.collected_at,OLD.delivered_at,OLD.physical_open) THEN RETURN NEW;END IF;
 RAISE EXCEPTION 'Invalid physical delivery transition' USING ERRCODE='23514';
END;$$;
CREATE OR REPLACE FUNCTION delivery_validate_job(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE j delivery_jobs;e delivery_events;
BEGIN
 SELECT * INTO STRICT j FROM delivery_jobs WHERE order_id=target;
 SELECT * INTO STRICT e FROM delivery_events WHERE order_id=target AND version=j.version AND scope_id=j.scope_id;
 IF e.state<>j.state OR (SELECT count(*) FROM delivery_events WHERE order_id=target)<>j.version OR EXISTS(SELECT 1 FROM delivery_events WHERE order_id=target AND version>j.version) OR
 (e.details->>'assignee')::UUID IS DISTINCT FROM j.assignee OR (e.details->>'employee')::UUID IS DISTINCT FROM j.employee_id OR (e.details->>'link')::UUID IS DISTINCT FROM j.membership_event OR (e.details->>'epoch')::BIGINT IS DISTINCT FROM j.issued_epoch OR coalesce((e.details->>'physicalOpen')::BOOLEAN,false) IS DISTINCT FROM j.physical_open OR (e.details->>'collectedAt')::TIMESTAMPTZ IS DISTINCT FROM j.collected_at OR (e.details->>'deliveredAt')::TIMESTAMPTZ IS DISTINCT FROM j.delivered_at THEN RAISE EXCEPTION 'Delivery event/root projection incomplete' USING ERRCODE='23514';END IF;
 IF j.state<>'UNASSIGNED' AND NOT EXISTS(SELECT 1 FROM resource_link_events l JOIN resources r ON r.id=l.resource_id WHERE l.id=j.membership_event AND l.resource_id=j.employee_id AND l.user_id=j.assignee AND l.scope_id=(SELECT resource_scope FROM checkout_scopes WHERE id=j.scope_id) AND l.issued_epoch=j.issued_epoch AND l.state='ACTIVE' AND r.kind='STAFF') THEN RAISE EXCEPTION 'Delivery assigned membership proof missing' USING ERRCODE='23514';END IF;
 IF j.collected_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=j.order_id AND c.scope_id=j.scope_id AND c.collected_at=j.collected_at) THEN RAISE EXCEPTION 'Delivery collection fact missing' USING ERRCODE='23514';END IF;
 IF j.state='DELIVERED' AND NOT EXISTS(SELECT 1 FROM delivery_completions WHERE order_id=j.order_id) THEN RAISE EXCEPTION 'Recipient completion proof missing' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION delivery_validate_collection(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE c delivery_collections;e delivery_events;resource UUID;
BEGIN
 SELECT * INTO STRICT c FROM delivery_collections WHERE order_id=target;
 SELECT * INTO STRICT e FROM delivery_events WHERE id=c.event_id AND order_id=target AND scope_id=c.scope_id AND operation='COLLECT';
 IF NOT EXISTS(SELECT 1 FROM operation_readiness WHERE order_id=target AND scope_id=c.scope_id AND event_id=c.readiness_event) OR NOT EXISTS(SELECT 1 FROM delivery_jobs WHERE order_id=target AND collected_at=c.collected_at AND assignee=e.actor_id) THEN RAISE EXCEPTION 'Delivery collection readiness/actor mismatch' USING ERRCODE='23514';END IF;
 PERFORM operation_validate_readiness(target);
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id LEFT JOIN delivery_issues i ON i.allocation_id=a.id WHERE a.order_id=target AND src.ingredient_id IS NULL AND (i.allocation_id IS NULL OR i.quantity<>a.quantity OR i.order_id<>a.order_id OR i.scope_id<>a.scope_id)) OR
 EXISTS(SELECT 1 FROM delivery_issues i JOIN checkout_stock_allocations a ON a.id=i.allocation_id JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id JOIN inventory_movements m ON m.id=i.movement_id JOIN inventory_effects effect ON effect.id=m.effect_id WHERE i.order_id=target AND (a.order_id<>i.order_id OR a.scope_id<>i.scope_id OR src.ingredient_id IS NOT NULL OR m.kind<>'L_ISSUE' OR m.quantity<>-i.quantity OR m.lot_id<>a.lot_id OR m.scope_id<>a.inventory_scope OR effect.scope_id<>a.inventory_scope OR effect.kind<>'DELIVERY_ISSUED' OR effect.actor_id<>e.actor_id OR i.quantity<>a.quantity)) THEN RAISE EXCEPTION 'Once-only delivery stock issue incomplete' USING ERRCODE='23514';END IF;
 IF (SELECT count(*) FROM delivery_occupancy_publications WHERE effect_id=e.id)<>(SELECT count(DISTINCT resource_id) FROM checkout_resource_allocations WHERE order_id=target) OR EXISTS(SELECT 1 FROM delivery_occupancy_publications p JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.effect_id=e.id AND (v.resource_id<>p.resource_id OR v.evidence_ref<>e.id OR NOT EXISTS(SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=target AND a.resource_id=p.resource_id))) THEN RAISE EXCEPTION 'Delivery store-booking closure incomplete' USING ERRCODE='23514';END IF;
 PERFORM checkout_validate_order(target);
 FOR resource IN SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=target LOOP PERFORM checkout_validate_resource(resource);END LOOP;
END;$$;
CREATE FUNCTION delivery_validate_completion(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE c delivery_completions;e delivery_events;p fulfillment_proofs;j delivery_jobs;
BEGIN
 SELECT * INTO STRICT c FROM delivery_completions WHERE order_id=target;
 SELECT * INTO STRICT e FROM delivery_events WHERE id=c.event_id AND order_id=target AND scope_id=c.scope_id AND operation='DELIVER' AND state='DELIVERED';
 SELECT * INTO STRICT p FROM fulfillment_proofs WHERE id=c.proof_id AND order_id=target AND scope_id=c.scope_id;
 SELECT * INTO STRICT j FROM delivery_jobs WHERE order_id=target;
 IF p.created_at>e.created_at OR p.expires_at<=e.created_at OR p.revision<>(SELECT max(revision) FROM fulfillment_proofs WHERE order_id=target) OR NOT EXISTS(SELECT 1 FROM users WHERE id=p.owner_id AND status='ACTIVE' AND email_verified_at IS NOT NULL AND security_epoch=p.issued_epoch) OR j.delivered_at IS NULL OR j.delivered_at>e.created_at OR (e.details->>'proofId')::UUID IS DISTINCT FROM p.id OR j.assignee<>e.actor_id OR j.state<>'DELIVERED' OR j.physical_open THEN RAISE EXCEPTION 'Delivery recipient proof mismatch' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM delivery_incidents WHERE order_id=target) THEN RAISE EXCEPTION 'Unresolved delivery incident blocks new completion' USING ERRCODE='23514';END IF;
 PERFORM operation_validate_readiness(target);
END;$$;
CREATE OR REPLACE FUNCTION delivery_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e delivery_events;
BEGIN
 IF TG_TABLE_NAME='delivery_jobs' THEN PERFORM delivery_validate_job(NEW.order_id);RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM delivery_events WHERE id=(CASE TG_TABLE_NAME WHEN 'delivery_events' THEN (to_jsonb(NEW)->>'id')::UUID WHEN 'audit_events' THEN (to_jsonb(NEW)->>'resource_ref')::UUID ELSE (to_jsonb(NEW)->>'event_id')::UUID END);
 IF (SELECT count(*) FROM delivery_receipts WHERE event_id=e.id)<>1 OR (SELECT count(*) FROM audit_events WHERE resource_type='DELIVERY_EFFECT' AND resource_ref=e.id::TEXT AND actor_ref=e.actor_id::TEXT AND action='L_'||e.operation AND outcome='SUCCESS')<>1 THEN RAISE EXCEPTION 'Delivery event receipt audit incomplete' USING ERRCODE='23514';END IF;
 IF e.operation NOT IN ('ASSIGN','WITHDRAW') THEN
  IF e.grant_id IS NOT NULL OR e.actor_id::TEXT IS DISTINCT FROM e.details->>'assignee' OR (e.operation='CLAIM' AND e.state<>'CLAIMED') OR (e.operation='COLLECT' AND e.state<>'COLLECTED') OR (e.operation='TRANSIT' AND e.state<>'IN_TRANSIT') OR (e.operation='DELIVER' AND e.state<>'DELIVERED') OR (e.operation='FAIL' AND e.state<>'FAILED') THEN RAISE EXCEPTION 'Current-assigned delivery actor/state mismatch' USING ERRCODE='23514';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM delivery_dispatch_grants g JOIN operation_grants o ON o.id=g.operation_grant WHERE g.id=e.grant_id AND g.scope_id=e.scope_id AND g.subject_id=e.actor_id AND o.subject_id=e.actor_id AND o.scope_id=e.scope_id AND g.created_at<=e.created_at AND g.valid_until>e.created_at AND (g.revoked_at IS NULL OR g.revoked_at>e.created_at)) OR coalesce(length(btrim(e.details->>'reason')),0) NOT BETWEEN 1 AND 500 THEN RAISE EXCEPTION 'Delivery dispatch authority/reason missing' USING ERRCODE='23514';END IF;
  IF e.operation='ASSIGN' AND (e.state<>'ASSIGNED' OR coalesce((e.details->>'eligibleAccounts')::INT,0)<1 OR e.details->>'eligibleAccounts' IS DISTINCT FROM e.details->>'readyAccounts') THEN RAISE EXCEPTION 'Universal staff capability coverage missing' USING ERRCODE='23514';END IF;
 END IF;
 IF e.operation='COLLECT' THEN PERFORM delivery_validate_collection(e.order_id);END IF;
 IF e.operation='DELIVER' THEN PERFORM delivery_validate_completion(e.order_id);END IF;
 IF e.operation IN ('FAIL','INCIDENT') AND NOT EXISTS(SELECT 1 FROM delivery_incidents WHERE event_id=e.id AND order_id=e.order_id AND scope_id=e.scope_id) THEN RAISE EXCEPTION 'Delivery incident fact missing' USING ERRCODE='23514';END IF;
 PERFORM delivery_validate_job(e.order_id);RETURN NEW;
END;$$;
CREATE FUNCTION delivery_physical_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID;
BEGIN
 IF TG_TABLE_NAME='delivery_completions' THEN PERFORM delivery_validate_completion(NEW.order_id);RETURN NEW;
 ELSIF TG_TABLE_NAME='delivery_incidents' THEN IF NOT EXISTS(SELECT 1 FROM delivery_events WHERE id=NEW.event_id AND order_id=NEW.order_id AND scope_id=NEW.scope_id AND operation IN ('FAIL','INCIDENT')) THEN RAISE EXCEPTION 'Delivery incident event missing' USING ERRCODE='23514';END IF;RETURN NEW;
 ELSIF TG_TABLE_NAME='inventory_effects' THEN SELECT i.order_id INTO STRICT target FROM delivery_issues i JOIN inventory_movements m ON m.id=i.movement_id WHERE m.effect_id=NEW.id;
 ELSIF TG_TABLE_NAME='inventory_movements' THEN SELECT order_id INTO STRICT target FROM delivery_issues WHERE movement_id=NEW.id;
 ELSIF TG_TABLE_NAME='delivery_occupancy_publications' THEN SELECT order_id INTO STRICT target FROM delivery_events WHERE id=NEW.effect_id;
 ELSE target=NEW.order_id;END IF;
 PERFORM delivery_validate_collection(target);RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['delivery_collections','delivery_issues','delivery_occupancy_publications','delivery_completions','delivery_incidents'] LOOP
  EXECUTE format('CREATE TRIGGER delivery_physical_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER delivery_physical_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE CONSTRAINT TRIGGER delivery_physical_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION delivery_physical_complete()',t);
 END LOOP;END;$$;
CREATE CONSTRAINT TRIGGER delivery_issue_movement_complete AFTER INSERT ON inventory_movements DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='L_ISSUE') EXECUTE FUNCTION delivery_physical_complete();
CREATE CONSTRAINT TRIGGER delivery_issue_effect_complete AFTER INSERT ON inventory_effects DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='DELIVERY_ISSUED') EXECUTE FUNCTION delivery_physical_complete();
