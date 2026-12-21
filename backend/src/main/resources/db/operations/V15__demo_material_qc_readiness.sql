-- W2 explicit DEMO_WORK_1 execution only, no scopes/people/keys/stock/activation seeded.
-- V1-V14 source bytes/history remain intact; exact old constraints/function body asserted.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_effects'::regclass AND conname='inventory_effects_kind_check';
 IF actual IS DISTINCT FROM $old$CHECK (((kind)::text = ANY ((ARRAY['RECEIPT_DRAFTED'::character varying, 'RECEIPT_REVISED'::character varying, 'RECEIPT_POSTED'::character varying, 'RECEIPT_VOIDED'::character varying, 'QC_REVIEWED'::character varying, 'INCIDENT_RECORDED'::character varying, 'SOURCE_CORRECTED'::character varying])::text[])))$old$ AND actual IS DISTINCT FROM $restored$CHECK (((kind)::text = ANY (ARRAY[('RECEIPT_DRAFTED'::character varying)::text, ('RECEIPT_REVISED'::character varying)::text, ('RECEIPT_POSTED'::character varying)::text, ('RECEIPT_VOIDED'::character varying)::text, ('QC_REVIEWED'::character varying)::text, ('INCIDENT_RECORDED'::character varying)::text, ('SOURCE_CORRECTED'::character varying)::text])))$restored$ THEN RAISE EXCEPTION 'Unsupported inventory execution boundary' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_kind_check';
 IF actual IS DISTINCT FROM $old$CHECK (((kind)::text = ANY ((ARRAY['CREDIT'::character varying, 'REVERSAL'::character varying])::text[])))$old$ AND actual IS DISTINCT FROM $restored$CHECK (((kind)::text = ANY (ARRAY[('CREDIT'::character varying)::text, ('REVERSAL'::character varying)::text])))$restored$ THEN RAISE EXCEPTION 'Unsupported inventory execution boundary' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='inventory_movements'::regclass AND conname='inventory_movements_check';
 IF actual IS DISTINCT FROM $old$CHECK (((((kind)::text = 'CREDIT'::text) AND (quantity > (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL)) OR (((kind)::text = 'REVERSAL'::text) AND (quantity < (0)::numeric) AND (original_id IS NOT NULL) AND (approval_id IS NOT NULL))))$old$ AND actual IS DISTINCT FROM $restored$CHECK (((((kind)::text = 'CREDIT'::text) AND (quantity > (0)::numeric) AND (original_id IS NULL) AND (approval_id IS NULL)) OR (((kind)::text = 'REVERSAL'::text) AND (quantity < (0)::numeric) AND (original_id IS NOT NULL) AND (approval_id IS NOT NULL))))$restored$ THEN RAISE EXCEPTION 'Unsupported inventory execution boundary' USING ERRCODE='23514';END IF;
END;$guard$;
ALTER TABLE inventory_effects DROP CONSTRAINT inventory_effects_kind_check;
ALTER TABLE inventory_effects ADD CONSTRAINT inventory_effects_kind_check CHECK(kind IN ('RECEIPT_DRAFTED','RECEIPT_REVISED','RECEIPT_POSTED','RECEIPT_VOIDED','QC_REVIEWED','INCIDENT_RECORDED','SOURCE_CORRECTED','WORK_USED'));
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_kind_check;
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_check;
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_kind_check CHECK(kind IN ('CREDIT','REVERSAL','CONSUME'));
ALTER TABLE inventory_movements ADD CONSTRAINT inventory_movements_check CHECK(
 (kind='CREDIT' AND quantity>0 AND original_id IS NULL AND approval_id IS NULL) OR
 (kind='REVERSAL' AND quantity<0 AND original_id IS NOT NULL AND approval_id IS NOT NULL) OR
 (kind='CONSUME' AND quantity<0 AND original_id IS NULL AND approval_id IS NULL));
ALTER TABLE operation_events DROP CONSTRAINT operation_events_operation_check;
ALTER TABLE operation_events DROP CONSTRAINT operation_event_authority;
ALTER TABLE operation_events ADD CONSTRAINT operation_events_operation_check CHECK(operation IN ('ACCEPT','REJECT','RELEASE','ASSIGN','UNASSIGN','CLAIM','START','FINISH','PACK','INCIDENT','READY'));
ALTER TABLE operation_events ADD CONSTRAINT operation_event_authority CHECK(
 (operation IN ('ACCEPT','REJECT','RELEASE','ASSIGN','UNASSIGN','READY') AND authority_id IS NOT NULL AND num_nonnulls(worker_employee,worker_link,worker_epoch)=0) OR
 (operation IN ('CLAIM','START','FINISH','PACK','INCIDENT') AND authority_id IS NULL AND num_nonnulls(worker_employee,worker_link,worker_epoch)=3));
ALTER TABLE operation_tasks DROP CONSTRAINT operation_tasks_state_check;
ALTER TABLE operation_tasks ADD CONSTRAINT operation_tasks_state_check CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED','RUNNING','DONE','BLOCKED'));
ALTER TABLE operation_tasks ADD COLUMN started_at TIMESTAMPTZ CHECK(started_at IS NULL OR isfinite(started_at));
ALTER TABLE operation_tasks ADD COLUMN finished_at TIMESTAMPTZ CHECK(finished_at IS NULL OR isfinite(finished_at));
ALTER TABLE operation_tasks ADD COLUMN physical_open BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE operation_tasks ADD COLUMN qc_outcome TEXT CHECK(qc_outcome IN ('PASS','FAIL'));
ALTER TABLE operation_tasks ADD COLUMN qc_evidence UUID REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE operation_tasks ADD COLUMN packing_evidence UUID REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE operation_tasks ADD CONSTRAINT operation_physical_times CHECK((started_at IS NULL AND finished_at IS NULL AND NOT physical_open AND qc_outcome IS NULL AND qc_evidence IS NULL AND packing_evidence IS NULL) OR
 (started_at IS NOT NULL AND ((physical_open AND finished_at IS NULL AND qc_outcome IS NULL AND qc_evidence IS NULL AND packing_evidence IS NULL) OR (NOT physical_open AND finished_at IS NOT NULL AND finished_at>=started_at AND qc_outcome IS NOT NULL AND qc_evidence IS NOT NULL))));
CREATE UNIQUE INDEX operation_one_active_worker ON operation_tasks(employee_id) WHERE physical_open;
CREATE TABLE operation_material_plans (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,material_count SMALLINT NOT NULL CHECK(material_count BETWEEN 0 AND 2000),
 event_id UUID NOT NULL REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_releases(order_id,scope_id) ON DELETE RESTRICT,
 UNIQUE(order_id,scope_id)
);
CREATE TABLE operation_material_bindings (
 task_id UUID NOT NULL,allocation_id UUID NOT NULL REFERENCES checkout_stock_allocations(id) ON DELETE RESTRICT,
 order_id UUID NOT NULL,scope_id UUID NOT NULL,quantity NUMERIC NOT NULL CHECK(quantity>0 AND quantity<=999999999999999999.999999 AND scale(quantity)<=6),
 PRIMARY KEY(task_id,allocation_id),
 FOREIGN KEY(task_id,scope_id) REFERENCES operation_tasks(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_material_plans(order_id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE operation_consumptions (
 task_id UUID NOT NULL,allocation_id UUID NOT NULL,order_id UUID NOT NULL,scope_id UUID NOT NULL,
 quantity NUMERIC NOT NULL CHECK(quantity>0 AND quantity<=999999999999999999.999999 AND scale(quantity)<=6),
 movement_id UUID NOT NULL UNIQUE REFERENCES inventory_movements(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 PRIMARY KEY(task_id,allocation_id),FOREIGN KEY(task_id,allocation_id) REFERENCES operation_material_bindings(task_id,allocation_id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_material_plans(order_id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE operation_work_incidents (
 id UUID PRIMARY KEY,task_id UUID NOT NULL,scope_id UUID NOT NULL,
 kind TEXT NOT NULL CHECK(kind IN ('SHORTAGE','EXCESS','DAMAGED','QC_FAILED','OVERRUN')),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 1 AND 500),
 event_id UUID NOT NULL UNIQUE REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(task_id,scope_id) REFERENCES operation_tasks(id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE operation_readiness (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,coverage JSONB NOT NULL CHECK(jsonb_typeof(coverage)='array'),
 event_id UUID NOT NULL UNIQUE REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_releases(order_id,scope_id) ON DELETE RESTRICT
);
CREATE OR REPLACE FUNCTION operation_task_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'UNASSIGNED' OR NEW.version<>0 OR NEW.started_at IS NOT NULL THEN RAISE EXCEPTION 'Work begins unassigned' USING ERRCODE='23514';END IF;RETURN NEW;
 END IF;
 IF TG_OP<>'UPDATE' OR NEW.version<>OLD.version+1 OR
 (to_jsonb(NEW)-ARRAY['state','version','assignee','employee_id','membership_event','issued_epoch','started_at','finished_at','physical_open','qc_outcome','qc_evidence','packing_evidence']) IS DISTINCT FROM
 (to_jsonb(OLD)-ARRAY['state','version','assignee','employee_id','membership_event','issued_epoch','started_at','finished_at','physical_open','qc_outcome','qc_evidence','packing_evidence']) THEN
 RAISE EXCEPTION 'Work identity/revision immutable' USING ERRCODE='23514';END IF;
 IF OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') THEN
  IF NOT ((OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state IN ('ASSIGNED','UNASSIGNED')) OR (OLD.state='ASSIGNED' AND NEW.state='CLAIMED')) OR
   (NEW.state='CLAIMED' AND (NEW.assignee,NEW.employee_id,NEW.membership_event,NEW.issued_epoch) IS DISTINCT FROM (OLD.assignee,OLD.employee_id,OLD.membership_event,OLD.issued_epoch)) OR
   (NEW.started_at,NEW.finished_at,NEW.physical_open,NEW.qc_outcome,NEW.qc_evidence,NEW.packing_evidence) IS DISTINCT FROM (OLD.started_at,OLD.finished_at,OLD.physical_open,OLD.qc_outcome,OLD.qc_evidence,OLD.packing_evidence) THEN
   RAISE EXCEPTION 'Invalid assignment transition' USING ERRCODE='23514';END IF;
 ELSE
  IF (NEW.assignee,NEW.employee_id,NEW.membership_event,NEW.issued_epoch) IS DISTINCT FROM (OLD.assignee,OLD.employee_id,OLD.membership_event,OLD.issued_epoch) THEN RAISE EXCEPTION 'Started assignment retained' USING ERRCODE='23514';END IF;
  IF OLD.state='CLAIMED' AND NEW.state='RUNNING' THEN
   IF NEW.started_at IS NULL OR NEW.started_at>clock_timestamp() OR NOT NEW.physical_open OR NEW.finished_at IS NOT NULL OR NEW.qc_outcome IS NOT NULL THEN RAISE EXCEPTION 'Invalid physical start' USING ERRCODE='23514';END IF;
  ELSIF OLD.state='RUNNING' AND NEW.state IN ('DONE','BLOCKED') AND NEW.finished_at IS NOT NULL THEN
   IF NEW.started_at IS DISTINCT FROM OLD.started_at OR NEW.finished_at>clock_timestamp() OR NEW.physical_open OR NEW.qc_evidence IS NULL OR (NEW.qc_outcome='PASS')<>(NEW.state='DONE') OR (NEW.qc_outcome='FAIL' AND NEW.packing_evidence IS NOT NULL) THEN RAISE EXCEPTION 'Invalid QC completion' USING ERRCODE='23514';END IF;
  ELSIF OLD.state='DONE' AND NEW.state='DONE' AND OLD.packing_evidence IS NULL AND NEW.packing_evidence IS NOT NULL THEN
   IF (NEW.started_at,NEW.finished_at,NEW.physical_open,NEW.qc_outcome,NEW.qc_evidence) IS DISTINCT FROM (OLD.started_at,OLD.finished_at,OLD.physical_open,OLD.qc_outcome,OLD.qc_evidence) THEN RAISE EXCEPTION 'Packing attestation preserves completed work' USING ERRCODE='23514';END IF;
  ELSIF OLD.state IN ('ASSIGNED','CLAIMED','RUNNING','DONE') AND NEW.state='BLOCKED' THEN
   IF (NEW.started_at,NEW.finished_at,NEW.physical_open,NEW.qc_outcome,NEW.qc_evidence,NEW.packing_evidence) IS DISTINCT FROM (OLD.started_at,OLD.finished_at,OLD.physical_open,OLD.qc_outcome,OLD.qc_evidence,OLD.packing_evidence) THEN RAISE EXCEPTION 'Incident cannot undo physical facts' USING ERRCODE='23514';END IF;
  ELSE RAISE EXCEPTION 'Invalid physical work transition' USING ERRCODE='23514';END IF;
 END IF;
 RETURN NEW;
END;$$;
CREATE OR REPLACE FUNCTION operation_validate_task(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t operation_tasks;e operation_events;
BEGIN
 SELECT * INTO STRICT t FROM operation_tasks WHERE id=target;
 IF NOT EXISTS(SELECT 1 FROM operation_orders WHERE order_id=t.order_id AND scope_id=t.scope_id AND state='ACCEPTED') OR
 NOT EXISTS(SELECT 1 FROM checkout_orders o CROSS JOIN LATERAL jsonb_array_elements(o.consent_snapshot->'work') w WHERE o.id=t.order_id AND w->>'job'=t.job_ref AND (w->>'task')::UUID=t.task_ref AND (w->>'start')::TIMESTAMPTZ=t.scheduled_from AND (w->>'end')::TIMESTAMPTZ=t.scheduled_until) OR
 NOT EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=t.order_id AND a.job_ref=t.job_ref AND a.resource_id=t.booked_staff AND r.kind='STAFF' AND a.start_at>=t.scheduled_from AND a.end_at<=t.scheduled_until AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id AND n->>'kind'='STAFF')) THEN
 RAISE EXCEPTION 'Task requires exact immutable scheduled work and staff allocation' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM checkout_orders o JOIN checkout_plan_versions p ON p.id=o.plan_id
 CROSS JOIN LATERAL jsonb_array_elements(p.payload->'plans') plan CROSS JOIN LATERAL jsonb_array_elements(plan->'tasks') task
 WHERE o.id=t.order_id AND (plan->>'versionId')::UUID=t.plan_id AND plan->>'kind'=t.product_kind
 AND (plan->'signature'->>'recipeVersionId')::UUID IS NOT DISTINCT FROM t.recipe_version
 AND (task->>'id')::UUID=t.task_ref AND task->>'stage'=t.stage AND task->'needs'=t.needs AND task->'predecessors'=t.predecessors
 AND t.scheduled_until=t.scheduled_from+((task->>'durationSeconds')::BIGINT*interval '1 second')) THEN
 RAISE EXCEPTION 'Task immutable plan binding missing' USING ERRCODE='23514';END IF;
 IF t.version=0 THEN IF t.state<>'UNASSIGNED' THEN RAISE EXCEPTION 'Task initial state' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO STRICT e FROM operation_events WHERE target_id=t.id ORDER BY version DESC LIMIT 1;
  IF e.order_id<>t.order_id OR e.scope_id<>t.scope_id OR e.version<>t.version OR e.state<>t.state OR
   (SELECT count(*) FROM operation_events WHERE target_id=t.id)<>t.version OR
 (e.details-ARRAY['qcOutcome','packingChecked','note']) IS DISTINCT FROM jsonb_build_object('assignee',t.assignee,'employeeId',t.employee_id,'linkEvent',t.membership_event,'epoch',t.issued_epoch::TEXT) THEN
   RAISE EXCEPTION 'Task event projection incomplete' USING ERRCODE='23514';END IF;
 END IF;
 IF t.started_at IS NOT NULL THEN
  IF (SELECT count(*) FROM operation_material_bindings WHERE task_id=t.id)<>(SELECT count(*) FROM operation_consumptions WHERE task_id=t.id) OR NOT EXISTS(SELECT 1 FROM operation_events WHERE target_id=t.id AND operation='START') THEN RAISE EXCEPTION 'Started task consumption incomplete' USING ERRCODE='23514';END IF;
 ELSE IF EXISTS(SELECT 1 FROM operation_consumptions WHERE task_id=t.id) THEN RAISE EXCEPTION 'Unstarted task cannot consume' USING ERRCODE='23514';END IF;END IF;
 IF t.qc_evidence IS NOT NULL AND NOT EXISTS(SELECT 1 FROM operation_events proof WHERE proof.id=t.qc_evidence AND proof.target_id=t.id AND proof.operation='FINISH' AND proof.details->>'qcOutcome'=t.qc_outcome AND proof.actor_id=t.assignee AND length(btrim(proof.details->>'note')) BETWEEN 1 AND 500 AND ((proof.details->>'packingChecked')::BOOLEAN=(t.packing_evidence IS NOT DISTINCT FROM t.qc_evidence))) THEN RAISE EXCEPTION 'QC evidence mismatch' USING ERRCODE='23514';END IF;
 IF t.packing_evidence IS NOT NULL AND ((t.packing_evidence IS DISTINCT FROM t.qc_evidence AND NOT EXISTS(SELECT 1 FROM operation_events packing_proof WHERE packing_proof.id=t.packing_evidence AND packing_proof.target_id=t.id AND packing_proof.operation='PACK' AND packing_proof.actor_id=t.assignee AND packing_proof.details->>'packingChecked'='true' AND length(btrim(packing_proof.details->>'note')) BETWEEN 1 AND 500)) OR t.qc_outcome<>'PASS' OR EXISTS(SELECT 1 FROM operation_tasks child CROSS JOIN LATERAL jsonb_array_elements(child.predecessors) edge WHERE child.order_id=t.order_id AND child.job_ref=t.job_ref AND (edge->>'predecessor')::UUID=t.task_ref)) THEN RAISE EXCEPTION 'Only terminal job work can attest packing' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION operation_validate_materials(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE p operation_material_plans;
BEGIN
 SELECT * INTO STRICT p FROM operation_material_plans WHERE order_id=target;
 IF NOT EXISTS(SELECT 1 FROM operation_events WHERE id=p.event_id AND order_id=target AND scope_id=p.scope_id AND operation='START') OR p.material_count<>(SELECT count(*) FROM operation_material_bindings WHERE order_id=target) OR
 EXISTS(SELECT 1 FROM operation_material_bindings b JOIN operation_tasks t ON t.id=b.task_id JOIN checkout_stock_allocations a ON a.id=b.allocation_id JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id
 WHERE b.order_id=target AND (t.order_id<>b.order_id OR a.order_id<>b.order_id OR b.scope_id<>t.scope_id OR b.scope_id<>a.scope_id OR s.ingredient_id IS NULL OR a.required_until<>t.scheduled_until)) OR
 EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id WHERE a.order_id=target AND s.ingredient_id IS NOT NULL AND a.quantity<>(SELECT coalesce(sum(quantity),0) FROM operation_material_bindings WHERE allocation_id=a.id)) OR
 EXISTS(SELECT 1 FROM operation_consumptions c JOIN operation_material_bindings b ON b.task_id=c.task_id AND b.allocation_id=c.allocation_id JOIN checkout_stock_allocations a ON a.id=c.allocation_id JOIN inventory_movements m ON m.id=c.movement_id JOIN inventory_effects e ON e.id=m.effect_id
 WHERE c.order_id=target AND (c.quantity<>b.quantity OR c.scope_id<>b.scope_id OR c.order_id<>b.order_id OR m.quantity<>-c.quantity OR m.kind<>'CONSUME' OR m.lot_id<>a.lot_id OR m.scope_id<>a.inventory_scope OR e.kind<>'WORK_USED' OR NOT EXISTS(SELECT 1 FROM operation_events op WHERE op.target_id=c.task_id AND op.operation='START' AND op.actor_id=e.actor_id))) THEN
 RAISE EXCEPTION 'Exact allocated material conservation/effect binding required' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION operation_validate_readiness(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE r operation_readiness;
BEGIN
 SELECT * INTO STRICT r FROM operation_readiness WHERE order_id=target;
 IF NOT EXISTS(SELECT 1 FROM operation_tasks WHERE order_id=target) OR EXISTS(SELECT 1 FROM operation_tasks WHERE order_id=target AND (state<>'DONE' OR qc_outcome IS DISTINCT FROM 'PASS' OR physical_open)) OR
 EXISTS(SELECT 1 FROM operation_tasks t WHERE t.order_id=target AND NOT EXISTS(SELECT 1 FROM operation_tasks pack WHERE pack.order_id=t.order_id AND pack.job_ref=t.job_ref AND pack.packing_evidence IS NOT NULL)) OR
 EXISTS(SELECT 1 FROM operation_work_incidents i JOIN operation_tasks t ON t.id=i.task_id WHERE t.order_id=target) OR
 r.coverage IS DISTINCT FROM (SELECT jsonb_agg(jsonb_build_object('task',id,'version',version::TEXT,'qc',qc_evidence,'packing',packing_evidence) ORDER BY id) FROM operation_tasks WHERE order_id=target) OR
 NOT EXISTS(SELECT 1 FROM operation_events WHERE id=r.event_id AND target_id=target AND operation='READY' AND state='READY' AND version=3) THEN
 RAISE EXCEPTION 'Readiness requires every exact task QC and terminal packing proof' USING ERRCODE='23514';END IF;
END;$$;
CREATE OR REPLACE FUNCTION operation_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e operation_events;
BEGIN
 IF TG_TABLE_NAME='operation_orders' THEN PERFORM operation_validate_order(NEW.order_id);RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM operation_events WHERE id=(CASE TG_TABLE_NAME WHEN 'operation_receipts' THEN to_jsonb(NEW)->>'event_id' ELSE to_jsonb(NEW)->>'id' END)::UUID;
 IF (SELECT count(*) FROM operation_receipts WHERE event_id=e.id)<>1 OR (SELECT count(*) FROM audit_events WHERE resource_type='OPERATION_EFFECT' AND resource_ref=e.id::TEXT AND action='OP_'||e.operation AND actor_ref=e.actor_id::TEXT AND outcome='SUCCESS')<>1 THEN RAISE EXCEPTION 'Operation event receipt audit incomplete' USING ERRCODE='23514';END IF;
 IF e.operation IN ('ACCEPT','REJECT') THEN PERFORM operation_validate_order(e.order_id);
 ELSIF e.operation='RELEASE' THEN PERFORM operation_validate_release(e.order_id);
 ELSIF e.operation='READY' THEN PERFORM operation_validate_readiness(e.order_id);
 ELSE PERFORM operation_validate_task(e.target_id);IF e.operation='START' THEN PERFORM operation_validate_materials(e.order_id);END IF;END IF;
 RETURN NEW;
END;$$;
CREATE FUNCTION operation_material_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID;
BEGIN
 IF TG_TABLE_NAME='operation_readiness' THEN PERFORM operation_validate_readiness(NEW.order_id);RETURN NEW;
 ELSIF TG_TABLE_NAME='operation_work_incidents' THEN
  IF NOT EXISTS(SELECT 1 FROM operation_events WHERE id=NEW.event_id AND target_id=NEW.task_id AND scope_id=NEW.scope_id AND (operation='INCIDENT' OR (NEW.kind='QC_FAILED' AND operation='FINISH')) AND state='BLOCKED') THEN RAISE EXCEPTION 'Work incident effect missing' USING ERRCODE='23514';END IF;RETURN NEW;
 ELSIF TG_TABLE_NAME='inventory_movements' THEN SELECT c.order_id INTO STRICT target FROM operation_consumptions c WHERE c.movement_id=NEW.id;
 ELSIF TG_TABLE_NAME='inventory_effects' THEN SELECT c.order_id INTO STRICT target FROM operation_consumptions c JOIN inventory_movements m ON m.id=c.movement_id WHERE m.effect_id=NEW.id;
 ELSE target=NEW.order_id;END IF;
 PERFORM operation_validate_materials(target);RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['operation_material_plans','operation_material_bindings','operation_consumptions','operation_work_incidents','operation_readiness'] LOOP
  EXECUTE format('CREATE TRIGGER operation_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER operation_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE CONSTRAINT TRIGGER operation_material_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION operation_material_complete()',t);
 END LOOP;END;$$;
CREATE CONSTRAINT TRIGGER operation_consumption_complete AFTER INSERT ON inventory_movements DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='CONSUME') EXECUTE FUNCTION operation_material_complete();
CREATE CONSTRAINT TRIGGER operation_consumption_effect_complete AFTER INSERT ON inventory_effects DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.kind='WORK_USED') EXECUTE FUNCTION operation_material_complete();
-- Actual unresolved overruns cannot be offered to new admissions just because a planned interval ended.
CREATE FUNCTION operation_unresolved_resource(resource UUID,as_of TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM operation_tasks t JOIN checkout_resource_allocations a ON a.order_id=t.order_id AND a.job_ref=t.job_ref WHERE t.physical_open AND t.scheduled_until<=as_of AND a.resource_id=resource AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id));
$$;
CREATE FUNCTION operation_admission_barrier() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF operation_unresolved_resource(NEW.resource_id,clock_timestamp()) THEN RAISE EXCEPTION 'Resource physical work unresolved' USING ERRCODE='23514';END IF;
 RETURN NEW;END;$$;
CREATE TRIGGER operation_admission_barrier BEFORE INSERT ON checkout_resource_allocations FOR EACH ROW EXECUTE FUNCTION operation_admission_barrier();
DO $guard$ BEGIN IF (SELECT prosrc FROM pg_proc WHERE oid='checkout_validate_order(uuid)'::regprocedure) IS DISTINCT FROM $old$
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
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>(SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='PAID_PENDING_REVIEW') OR b.held<>
   (SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='AWAITING_PAYMENT'))) THEN
   RAISE EXCEPTION 'Checkout held projection mismatch or unowned commitment' USING ERRCODE='23514'; END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id WHERE a.order_id=target AND a.unit_id<>l.unit_id) THEN
 RAISE EXCEPTION 'Checkout lot unit mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations WHERE order_id=target AND (required_until<o.expires_at OR required_until>o.window_until)) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=target AND
  (a.start_at<o.expires_at OR a.end_at>o.window_until OR a.units>r.units)) THEN
 RAISE EXCEPTION 'Checkout allocation outside held planning interval or physical units' USING ERRCODE='23514'; END IF;
END; $old$ THEN RAISE EXCEPTION 'Unsupported checkout commitment boundary' USING ERRCODE='23514';END IF;END;$guard$;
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
END; $$;

