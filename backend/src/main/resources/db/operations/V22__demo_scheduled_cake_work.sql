-- Optional approved DEMO_P03_1 execution; no source, authority or activation seeded.
DO $guard$ DECLARE actual TEXT;BEGIN
 SELECT pg_get_indexdef(indexrelid) INTO actual FROM pg_index WHERE indexrelid='operation_one_active_worker'::regclass;
 IF actual IS DISTINCT FROM format('CREATE UNIQUE INDEX operation_one_active_worker ON %I.operation_tasks USING btree (employee_id) WHERE physical_open',current_schema()) THEN RAISE EXCEPTION 'Unknown scheduled active-worker predecessor' USING ERRCODE='23514';END IF;
 SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint WHERE conrelid='operation_tasks'::regclass AND conname='operation_tasks_product_kind_check';
 IF actual IS DISTINCT FROM $expected$CHECK ((product_kind = ANY (ARRAY['MADE_TO_ORDER_DRINK'::text, 'FINISHED_STOCK_CAKE'::text])))$expected$ THEN RAISE EXCEPTION 'Unknown scheduled product-kind predecessor' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='operation_validate_task(uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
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
END;$expected$ THEN RAISE EXCEPTION 'Unknown scheduled work predecessor: operation_validate_task' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='physical_staff_sync()'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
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
END;$expected$ THEN RAISE EXCEPTION 'Unknown scheduled work predecessor: physical_staff_sync' USING ERRCODE='23514';END IF;
 SELECT prosrc INTO actual FROM pg_proc WHERE oid='physical_staff_validate(uuid,uuid)'::regprocedure;
 IF actual IS DISTINCT FROM $expected$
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
END;$expected$ THEN RAISE EXCEPTION 'Unknown scheduled work predecessor: physical_staff_validate' USING ERRCODE='23514';END IF;
END;$guard$;
ALTER TABLE operation_tasks ADD COLUMN attended BOOLEAN NOT NULL DEFAULT true;
ALTER TABLE operation_tasks ALTER COLUMN booked_staff DROP NOT NULL;
DROP INDEX operation_one_active_worker;
CREATE UNIQUE INDEX operation_one_active_worker ON operation_tasks(employee_id) WHERE physical_open AND attended;
ALTER TABLE operation_tasks DROP CONSTRAINT operation_tasks_product_kind_check;
ALTER TABLE operation_tasks ADD CONSTRAINT operation_tasks_product_kind_check CHECK(product_kind IN ('MADE_TO_ORDER_DRINK','FINISHED_STOCK_CAKE','SCHEDULED_CUSTOM_CAKE'));
ALTER TABLE operation_tasks ADD CONSTRAINT operation_task_attendance CHECK(
 (attended AND booked_staff IS NOT NULL AND (employee_id IS NULL OR employee_id=booked_staff)) OR
 (NOT attended AND booked_staff IS NULL AND product_kind='SCHEDULED_CUSTOM_CAKE'));
CREATE OR REPLACE FUNCTION operation_validate_task(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t operation_tasks;e operation_events;
BEGIN
 SELECT * INTO STRICT t FROM operation_tasks WHERE id=target;
 IF NOT EXISTS(SELECT 1 FROM operation_orders WHERE order_id=t.order_id AND scope_id=t.scope_id AND state='ACCEPTED') OR
 NOT EXISTS(SELECT 1 FROM checkout_orders o CROSS JOIN LATERAL jsonb_array_elements(o.consent_snapshot->'work') w WHERE o.id=t.order_id AND w->>'job'=t.job_ref AND (w->>'task')::UUID=t.task_ref AND (w->>'start')::TIMESTAMPTZ=t.scheduled_from AND (w->>'end')::TIMESTAMPTZ=t.scheduled_until) OR
 (t.attended AND NOT EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=t.order_id AND a.job_ref=t.job_ref AND a.resource_id=t.booked_staff AND r.kind='STAFF' AND a.start_at>=t.scheduled_from AND a.end_at<=t.scheduled_until AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id AND n->>'kind'='STAFF'))) THEN
 RAISE EXCEPTION 'Task requires exact immutable scheduled work and staff allocation' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM checkout_orders o JOIN checkout_plan_versions p ON p.id=o.plan_id
 CROSS JOIN LATERAL jsonb_array_elements(p.payload->'plans') plan CROSS JOIN LATERAL jsonb_array_elements(plan->'tasks') task
 WHERE o.id=t.order_id AND (plan->>'versionId')::UUID=t.plan_id AND plan->>'kind'=t.product_kind
 AND (plan->'signature'->>'recipeVersionId')::UUID IS NOT DISTINCT FROM t.recipe_version
 AND (task->>'id')::UUID=t.task_ref AND task->>'stage'=t.stage AND task->'needs'=t.needs AND task->'predecessors'=t.predecessors
 AND t.scheduled_until=t.scheduled_from+((task->>'durationSeconds')::BIGINT*interval '1 second')) THEN
 RAISE EXCEPTION 'Task immutable plan binding missing' USING ERRCODE='23514';END IF;
 IF t.attended IS DISTINCT FROM EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE n->>'kind'='STAFF') THEN RAISE EXCEPTION 'Attendance must match original needs' USING ERRCODE='23514';END IF;
 IF t.product_kind='SCHEDULED_CUSTOM_CAKE' THEN
  IF NOT EXISTS(SELECT 1 FROM scheduled_cake_orders WHERE order_id=t.order_id) OR (SELECT count(*) FROM jsonb_array_elements(t.needs) n WHERE n->>'kind'='STAFF')>1 OR EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE n->>'kind'='STAFF' AND ((n->>'units')::INT<>1 OR (n->>'fromOffset')::BIGINT<>0 OR t.scheduled_until<>t.scheduled_from+((n->>'untilOffset')::BIGINT*interval '1 second'))) THEN RAISE EXCEPTION 'Unsupported scheduled attendance/source' USING ERRCODE='23514';END IF;
 END IF;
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
CREATE OR REPLACE FUNCTION physical_staff_sync() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE row JSONB:=to_jsonb(NEW);prior JSONB:=to_jsonb(OLD);target UUID;work UUID;delivery UUID;opened TIMESTAMPTZ;closed TIMESTAMPTZ;affected INT;
BEGIN
 IF TG_TABLE_NAME='operation_tasks' AND NOT (row->>'attended')::BOOLEAN THEN RETURN NEW;END IF;
 IF TG_TABLE_NAME='operation_tasks' THEN work=(row->>'id')::UUID;opened=(row->>'started_at')::TIMESTAMPTZ;closed=(row->>'finished_at')::TIMESTAMPTZ;
 ELSE delivery=(row->>'order_id')::UUID;opened=(row->>'collected_at')::TIMESTAMPTZ;closed=(row->>'delivered_at')::TIMESTAMPTZ;END IF;
 IF (row->>'physical_open')::BOOLEAN AND NOT coalesce((prior->>'physical_open')::BOOLEAN,false) THEN
  INSERT INTO physical_staff_uses VALUES(gen_random_uuid(),(row->>'employee_id')::UUID,work,delivery,opened,NULL);
 ELSIF NOT (row->>'physical_open')::BOOLEAN AND coalesce((prior->>'physical_open')::BOOLEAN,false) THEN
  UPDATE physical_staff_uses SET closed_at=closed WHERE (work IS NOT NULL AND work_task=work OR delivery IS NOT NULL AND delivery_order=delivery) AND closed_at IS NULL;
  GET DIAGNOSTICS affected=ROW_COUNT;IF affected<>1 THEN RAISE EXCEPTION 'Physical source use missing' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END;$$;
CREATE OR REPLACE FUNCTION physical_staff_validate(work UUID,delivery UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t operation_tasks;j delivery_jobs;u physical_staff_uses;
BEGIN
 IF work IS NOT NULL THEN
  SELECT * INTO STRICT t FROM operation_tasks WHERE id=work;
  IF NOT t.attended THEN IF EXISTS(SELECT 1 FROM physical_staff_uses WHERE work_task=work) THEN RAISE EXCEPTION 'Passive work cannot occupy a worker continuously' USING ERRCODE='23514';END IF;RETURN;END IF;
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
CREATE FUNCTION scheduled_cake_time_allowed(paid_at TIMESTAMPTZ,window_start TIMESTAMPTZ,window_end TIMESTAMPTZ,as_of TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(isfinite(paid_at) AND isfinite(window_start) AND isfinite(window_end) AND isfinite(as_of) AND window_end>window_start AND as_of>=window_start AND as_of<window_end AND as_of>=paid_at+interval '24 hours',false);
$$;
CREATE FUNCTION scheduled_cake_assert_handover(target UUID,fact_at TIMESTAMPTZ) RETURNS void LANGUAGE plpgsql AS $$
DECLARE c scheduled_cake_orders;o checkout_orders;paid_at TIMESTAMPTZ;actual TIMESTAMPTZ:=clock_timestamp();
BEGIN
 SELECT * INTO c FROM scheduled_cake_orders WHERE order_id=target;IF NOT FOUND THEN RETURN;END IF;
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target;
 SELECT a.applied_at INTO STRICT paid_at FROM settlement_applications a WHERE a.order_id=target;
 IF NOT scheduled_cake_time_allowed(paid_at,o.window_from,o.window_until,actual) OR NOT scheduled_cake_time_allowed(paid_at,o.window_from,o.window_until,fact_at) OR fact_at>actual OR NOT EXISTS(SELECT 1 FROM scheduled_cake_plans p JOIN scheduled_cake_scopes s ON s.id=p.enrollment_id WHERE p.plan_id=c.plan_id AND s.revoked_at IS NULL AND s.created_at<=actual AND s.valid_until>actual) THEN RAISE EXCEPTION 'Scheduled cake handover requires original window and real 24-hour notice' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION scheduled_cake_handover_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE fact_at TIMESTAMPTZ;
BEGIN
 IF NOT EXISTS(SELECT 1 FROM scheduled_cake_orders WHERE order_id=NEW.order_id) THEN RETURN NEW;END IF;
 CASE TG_TABLE_NAME
 WHEN 'fulfillment_proofs' THEN fact_at=NEW.created_at;
 WHEN 'fulfillments' THEN SELECT created_at INTO STRICT fact_at FROM fulfillment_commands WHERE id=NEW.command_id;
 WHEN 'delivery_collections' THEN fact_at=NEW.collected_at;
 WHEN 'delivery_completions' THEN SELECT created_at INTO STRICT fact_at FROM delivery_events WHERE id=NEW.event_id;
 END CASE;
 PERFORM scheduled_cake_assert_handover(NEW.order_id,fact_at);RETURN NEW;
END;$$;
DO $$ DECLARE t TEXT;BEGIN FOREACH t IN ARRAY ARRAY['fulfillment_proofs','fulfillments','delivery_collections','delivery_completions'] LOOP
 EXECUTE format('CREATE CONSTRAINT TRIGGER scheduled_cake_handover_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_handover_complete()',t);
END LOOP;END;$$;
CREATE FUNCTION scheduled_cake_release_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c scheduled_cake_orders;e operation_events;
BEGIN
 SELECT * INTO c FROM scheduled_cake_orders WHERE order_id=NEW.order_id;IF NOT FOUND THEN RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM operation_events WHERE id=NEW.event_id;
 IF e.operation<>'RELEASE' OR e.at>=c.first_work_at OR clock_timestamp()>=c.first_work_at OR NOT EXISTS(SELECT 1 FROM scheduled_cake_plans p JOIN scheduled_cake_scopes s ON s.id=p.enrollment_id WHERE p.plan_id=c.plan_id AND s.revoked_at IS NULL AND s.valid_until>clock_timestamp()) THEN RAISE EXCEPTION 'Scheduled release missed original cutoff/policy' USING ERRCODE='23514';END IF;
 PERFORM scheduled_cake_validate_order(NEW.order_id);RETURN NEW;
END;$$;
CREATE CONSTRAINT TRIGGER scheduled_cake_release_complete AFTER INSERT ON operation_releases DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_release_complete();
