-- W1: explicit immutable task provenance and current assigned-only claim. No physical work/consumption.
ALTER TABLE operation_events DROP CONSTRAINT operation_events_operation_check;
ALTER TABLE operation_events ADD CONSTRAINT operation_events_operation_check CHECK(operation IN ('ACCEPT','REJECT','RELEASE','ASSIGN','UNASSIGN','CLAIM'));
ALTER TABLE operation_events ALTER COLUMN authority_id DROP NOT NULL;
ALTER TABLE operation_events ADD COLUMN details JSONB NOT NULL DEFAULT '{}'::JSONB CHECK(jsonb_typeof(details)='object');
ALTER TABLE operation_events ADD COLUMN worker_employee UUID REFERENCES resources(id) ON DELETE RESTRICT;
ALTER TABLE operation_events ADD COLUMN worker_link UUID REFERENCES resource_link_events(id) ON DELETE RESTRICT;
ALTER TABLE operation_events ADD COLUMN worker_epoch BIGINT CHECK(worker_epoch>=0);
ALTER TABLE operation_events ADD CONSTRAINT operation_event_authority CHECK(
 (operation IN ('ACCEPT','REJECT','RELEASE','ASSIGN','UNASSIGN') AND authority_id IS NOT NULL AND num_nonnulls(worker_employee,worker_link,worker_epoch)=0) OR
 (operation='CLAIM' AND authority_id IS NULL AND num_nonnulls(worker_employee,worker_link,worker_epoch)=3));
CREATE TABLE operation_releases (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,task_count SMALLINT NOT NULL CHECK(task_count BETWEEN 1 AND 200),
 event_id UUID NOT NULL UNIQUE REFERENCES operation_events(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(order_id,scope_id),
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_orders(order_id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE operation_tasks (
 id UUID PRIMARY KEY,order_id UUID NOT NULL,scope_id UUID NOT NULL,
 job_ref TEXT NOT NULL CHECK(length(job_ref) BETWEEN 1 AND 160),task_ref UUID NOT NULL,
 plan_id UUID NOT NULL,stage TEXT NOT NULL CHECK(stage ~ '^[A-Z][A-Z0-9_]{0,31}$'),
 recipe_version UUID REFERENCES recipe_versions(id) ON DELETE RESTRICT,
 product_kind TEXT NOT NULL CHECK(product_kind IN ('MADE_TO_ORDER_DRINK','FINISHED_STOCK_CAKE')),
 scheduled_from TIMESTAMPTZ NOT NULL,scheduled_until TIMESTAMPTZ NOT NULL,
 predecessors JSONB NOT NULL CHECK(jsonb_typeof(predecessors)='array'),
 needs JSONB NOT NULL CHECK(jsonb_typeof(needs)='array'),
 booked_staff UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 state TEXT NOT NULL CHECK(state IN ('UNASSIGNED','ASSIGNED','CLAIMED')),
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 assignee UUID REFERENCES users(id) ON DELETE RESTRICT,employee_id UUID REFERENCES resources(id) ON DELETE RESTRICT,
 membership_event UUID REFERENCES resource_link_events(id) ON DELETE RESTRICT,issued_epoch BIGINT CHECK(issued_epoch>=0),
 FOREIGN KEY(order_id,scope_id) REFERENCES operation_releases(order_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 CHECK(isfinite(scheduled_from) AND isfinite(scheduled_until) AND scheduled_until>scheduled_from),
 CHECK((state='UNASSIGNED' AND num_nonnulls(assignee,employee_id,membership_event,issued_epoch)=0) OR (state<>'UNASSIGNED' AND num_nonnulls(assignee,employee_id,membership_event,issued_epoch)=4)),
 CHECK(employee_id IS NULL OR employee_id=booked_staff),
 UNIQUE(order_id,job_ref,task_ref),UNIQUE(id,scope_id)
);
CREATE INDEX operation_tasks_assignee ON operation_tasks(scope_id,assignee,id);
CREATE FUNCTION operation_task_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'UNASSIGNED' OR NEW.version<>0 THEN RAISE EXCEPTION 'Work begins unassigned' USING ERRCODE='23514';END IF;RETURN NEW;
 END IF;
 IF TG_OP<>'UPDATE' OR NEW.version<>OLD.version+1 OR
 (to_jsonb(NEW)-ARRAY['state','version','assignee','employee_id','membership_event','issued_epoch']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version','assignee','employee_id','membership_event','issued_epoch']) OR
 NOT ((OLD.state IN ('UNASSIGNED','ASSIGNED','CLAIMED') AND NEW.state IN ('ASSIGNED','UNASSIGNED')) OR (OLD.state='ASSIGNED' AND NEW.state='CLAIMED')) OR
 (NEW.state='CLAIMED' AND (NEW.assignee,NEW.employee_id,NEW.membership_event,NEW.issued_epoch) IS DISTINCT FROM (OLD.assignee,OLD.employee_id,OLD.membership_event,OLD.issued_epoch)) THEN
 RAISE EXCEPTION 'Invalid assigned work transition' USING ERRCODE='23514';END IF;RETURN NEW;
END;$$;
CREATE FUNCTION operation_validate_task(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
 e.details IS DISTINCT FROM jsonb_build_object('assignee',t.assignee,'employeeId',t.employee_id,'linkEvent',t.membership_event,'epoch',t.issued_epoch::TEXT) THEN
   RAISE EXCEPTION 'Task event projection incomplete' USING ERRCODE='23514';END IF;
 END IF;
END;$$;
CREATE FUNCTION operation_validate_release(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE r operation_releases;t UUID;
BEGIN
 SELECT * INTO STRICT r FROM operation_releases WHERE order_id=target;
 IF r.task_count<>(SELECT count(*) FROM operation_tasks WHERE order_id=target) OR
 r.task_count<>(SELECT jsonb_array_length(consent_snapshot->'work') FROM checkout_orders WHERE id=target) OR
 NOT EXISTS(SELECT 1 FROM operation_events WHERE id=r.event_id AND operation='RELEASE' AND target_id=target AND order_id=target AND version=2 AND state='RELEASED') THEN
 RAISE EXCEPTION 'Work release incomplete' USING ERRCODE='23514';END IF;
 FOR t IN SELECT id FROM operation_tasks WHERE order_id=target LOOP PERFORM operation_validate_task(t);END LOOP;
END;$$;
CREATE OR REPLACE FUNCTION operation_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e operation_events;
BEGIN
 IF TG_TABLE_NAME='operation_orders' THEN PERFORM operation_validate_order(NEW.order_id);RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM operation_events WHERE id=(CASE TG_TABLE_NAME WHEN 'operation_receipts' THEN to_jsonb(NEW)->>'event_id' ELSE to_jsonb(NEW)->>'id' END)::UUID;
 IF (SELECT count(*) FROM operation_receipts WHERE event_id=e.id)<>1 OR
 (SELECT count(*) FROM audit_events WHERE resource_type='OPERATION_EFFECT' AND resource_ref=e.id::TEXT AND action='OP_'||e.operation AND actor_ref=e.actor_id::TEXT AND outcome='SUCCESS')<>1 THEN
 RAISE EXCEPTION 'Operation event receipt audit incomplete' USING ERRCODE='23514';END IF;
 IF e.operation IN ('ACCEPT','REJECT') THEN PERFORM operation_validate_order(e.order_id);
 ELSIF e.operation='RELEASE' THEN PERFORM operation_validate_release(e.order_id);
 ELSE PERFORM operation_validate_task(e.target_id);END IF;
 RETURN NEW;
END;$$;
CREATE FUNCTION operation_work_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='operation_releases' THEN PERFORM operation_validate_release(NEW.order_id);
 ELSE PERFORM operation_validate_task(NEW.id);END IF;RETURN NEW;
END;$$;
CREATE TRIGGER operation_tasks_root BEFORE INSERT OR UPDATE OR DELETE ON operation_tasks FOR EACH ROW EXECUTE FUNCTION operation_task_root();
CREATE TRIGGER operation_tasks_no_truncate BEFORE TRUNCATE ON operation_tasks FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
CREATE TRIGGER operation_releases_immutable BEFORE UPDATE OR DELETE ON operation_releases FOR EACH ROW EXECUTE FUNCTION payment_immutable();
CREATE TRIGGER operation_releases_no_truncate BEFORE TRUNCATE ON operation_releases FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
CREATE CONSTRAINT TRIGGER operation_tasks_complete AFTER INSERT OR UPDATE ON operation_tasks DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION operation_work_complete();
CREATE CONSTRAINT TRIGGER operation_releases_complete AFTER INSERT ON operation_releases DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION operation_work_complete();
