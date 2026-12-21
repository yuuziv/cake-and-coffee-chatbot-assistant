-- OPTIONAL simulation-only extension. Same Flyway history as V1-V11; never in the normal location.
-- No accounts, staff, grants, services, keys, balances or operational defaults are seeded.
CREATE TABLE simulation_refund_grants (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 employee_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 membership_event UUID NOT NULL REFERENCES resource_link_events(id) ON DELETE RESTRICT,
 capability TEXT NOT NULL CHECK(capability IN ('REQUEST','APPROVE')),
 issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL,
 revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))
);
CREATE TABLE simulation_refund_services (
 id UUID PRIMARY KEY, service_id UUID NOT NULL, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 credential_mac TEXT NOT NULL CHECK(credential_mac ~ '^[a-f0-9]{128}$'), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL,
 revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))
);
CREATE TABLE simulation_refund_budgets (
 application_id UUID PRIMARY KEY REFERENCES settlement_liabilities(application_id) ON DELETE RESTRICT,
 scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 credit_vnd BIGINT NOT NULL CHECK(credit_vnd>0), reserved_vnd BIGINT NOT NULL DEFAULT 0 CHECK(reserved_vnd>=0),
 completed_vnd BIGINT NOT NULL DEFAULT 0 CHECK(completed_vnd>=0), version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 CHECK(completed_vnd<=credit_vnd AND reserved_vnd<=credit_vnd-completed_vnd),
 UNIQUE(application_id,scope_id)
);
CREATE TABLE simulation_refund_requests (
 id UUID PRIMARY KEY, application_id UUID NOT NULL, scope_id UUID NOT NULL,
 requester_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 requester_employee UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 approver_id UUID REFERENCES users(id) ON DELETE RESTRICT,
 approver_employee UUID REFERENCES resources(id) ON DELETE RESTRICT,
 approval_grant UUID REFERENCES simulation_refund_grants(id) ON DELETE RESTRICT,
 amount_vnd BIGINT NOT NULL CHECK(amount_vnd>0),
 destination TEXT NOT NULL CHECK(destination ~ '^SIMULATED-OWNER-[a-f0-9-]{36}$'),
 state TEXT NOT NULL CHECK(state IN ('REQUESTED','APPROVED','UNKNOWN','SIMULATED_COMPLETED','REJECTED')),
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 instruction_id UUID NOT NULL UNIQUE, policy TEXT NOT NULL CHECK(policy='DEMO_REFUND_1'),
 simulation BOOLEAN NOT NULL CHECK(simulation),
 CHECK(num_nonnulls(approver_id,approver_employee,approval_grant) IN (0,3)),
 CHECK(state NOT IN ('APPROVED','UNKNOWN','SIMULATED_COMPLETED') OR num_nonnulls(approver_id,approver_employee,approval_grant)=3),
 CHECK(approver_id IS NULL OR approver_id<>requester_id),
 CHECK(approver_employee IS NULL OR approver_employee<>requester_employee),
 FOREIGN KEY(application_id,scope_id) REFERENCES simulation_refund_budgets(application_id,scope_id) ON DELETE RESTRICT,
 UNIQUE(id,scope_id)
);
CREATE TABLE simulation_refund_events (
 id UUID PRIMARY KEY, request_id UUID NOT NULL, scope_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>=0),
 operation TEXT NOT NULL CHECK(operation IN ('REQUEST','APPROVE','REJECT','UNKNOWN','COMPLETE')),
 state TEXT NOT NULL CHECK(state IN ('REQUESTED','APPROVED','UNKNOWN','SIMULATED_COMPLETED','REJECTED')),
 actor_ref TEXT NOT NULL CHECK((actor_ref='SYSTEM' OR actor_ref ~ '^[a-f0-9-]{36}$')),
 human_grant UUID REFERENCES simulation_refund_grants(id) ON DELETE RESTRICT,
 service_grant UUID REFERENCES simulation_refund_services(id) ON DELETE RESTRICT,
 source_review BOOLEAN NOT NULL, at TIMESTAMPTZ NOT NULL CHECK(isfinite(at)),
 CHECK(num_nonnulls(human_grant,service_grant)=1),
 CHECK((operation IN ('REQUEST','APPROVE','REJECT') AND human_grant IS NOT NULL AND actor_ref<>'SYSTEM') OR
       (operation IN ('UNKNOWN','COMPLETE') AND service_grant IS NOT NULL AND actor_ref='SYSTEM')),
 FOREIGN KEY(request_id,scope_id) REFERENCES simulation_refund_requests(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(request_id,version), UNIQUE(id,scope_id,actor_ref,operation)
);
CREATE TABLE simulation_refund_receipts (
 scope_id UUID NOT NULL, actor_ref TEXT NOT NULL, operation TEXT NOT NULL,
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'), key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 body_mac TEXT NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'), body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'), event_id UUID NOT NULL UNIQUE,
 PRIMARY KEY(scope_id,actor_ref,operation,key_mac),
 FOREIGN KEY(event_id,scope_id,actor_ref,operation) REFERENCES simulation_refund_events(id,scope_id,actor_ref,operation) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION simulation_refund_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN
  IF TG_TABLE_NAME='simulation_refund_requests' THEN
   IF NEW.state<>'REQUESTED' OR NEW.version<>0 THEN RAISE EXCEPTION 'Simulation refund must begin requested' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
 END IF;
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Simulation refund history retained' USING ERRCODE='23514'; END IF;
 IF NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Simulation refund revision' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='simulation_refund_budgets' THEN
  IF (to_jsonb(NEW)-ARRAY['reserved_vnd','completed_vnd','version']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['reserved_vnd','completed_vnd','version'])
  THEN RAISE EXCEPTION 'Simulation refund credit immutable' USING ERRCODE='23514'; END IF;
 ELSE
  IF (to_jsonb(NEW)-ARRAY['state','version','approver_id','approver_employee','approval_grant']) IS DISTINCT FROM
     (to_jsonb(OLD)-ARRAY['state','version','approver_id','approver_employee','approval_grant']) OR
     (OLD.approver_id IS NOT NULL AND (NEW.approver_id,NEW.approver_employee,NEW.approval_grant) IS DISTINCT FROM (OLD.approver_id,OLD.approver_employee,OLD.approval_grant)) OR
     NOT ((OLD.state='REQUESTED' AND NEW.state IN ('APPROVED','REJECTED')) OR
          (OLD.state='APPROVED' AND NEW.state IN ('UNKNOWN','REJECTED')) OR
          (OLD.state='UNKNOWN' AND NEW.state='SIMULATED_COMPLETED'))
  THEN RAISE EXCEPTION 'Simulation refund transition' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;
CREATE FUNCTION simulation_refund_validate_budget(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE b simulation_refund_budgets; l settlement_liabilities; r NUMERIC; c NUMERIC;
BEGIN
 SELECT * INTO STRICT b FROM simulation_refund_budgets WHERE application_id=target;
 SELECT * INTO STRICT l FROM settlement_liabilities WHERE application_id=target;
 IF b.scope_id<>l.scope_id OR b.credit_vnd<>l.amount_vnd OR l.money_class<>'UNAPPLIED_SIMULATED'
 THEN RAISE EXCEPTION 'Simulation refund credit binding' USING ERRCODE='23514'; END IF;
 SELECT coalesce(sum(amount_vnd) FILTER(WHERE state IN ('REQUESTED','APPROVED','UNKNOWN')),0),
        coalesce(sum(amount_vnd) FILTER(WHERE state='SIMULATED_COMPLETED'),0) INTO r,c
 FROM simulation_refund_requests WHERE application_id=target;
 IF r<>b.reserved_vnd OR c<>b.completed_vnd THEN RAISE EXCEPTION 'Simulation refund conservation' USING ERRCODE='23514'; END IF;
END; $$;
CREATE FUNCTION simulation_refund_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE q simulation_refund_requests; e simulation_refund_events;
BEGIN
 IF TG_TABLE_NAME='simulation_refund_budgets' THEN PERFORM simulation_refund_validate_budget(NEW.application_id); RETURN NEW; END IF;
 IF TG_TABLE_NAME='simulation_refund_events' THEN
  IF (SELECT count(*) FROM simulation_refund_receipts WHERE event_id=NEW.id)<>1 OR
     (SELECT count(*) FROM audit_events WHERE resource_type='SIMULATION_REFUND_EFFECT' AND resource_ref=NEW.id::TEXT
      AND action='SIM_REFUND_'||NEW.operation AND actor_ref=NEW.actor_ref AND outcome='SUCCESS')<>1
  THEN RAISE EXCEPTION 'Simulation refund effect incomplete' USING ERRCODE='23514'; END IF;
  SELECT * INTO STRICT q FROM simulation_refund_requests WHERE id=NEW.request_id;
 ELSE q=NEW; END IF;
 SELECT * INTO STRICT e FROM simulation_refund_events WHERE request_id=q.id ORDER BY version DESC LIMIT 1;
 IF e.scope_id<>q.scope_id OR e.version<>q.version OR e.state<>q.state OR
    e.operation<>(CASE q.state WHEN 'REQUESTED' THEN 'REQUEST' WHEN 'APPROVED' THEN 'APPROVE' WHEN 'UNKNOWN' THEN 'UNKNOWN' WHEN 'SIMULATED_COMPLETED' THEN 'COMPLETE' ELSE 'REJECT' END) OR
    (SELECT count(*) FROM simulation_refund_events WHERE request_id=q.id)<>q.version+1
 THEN RAISE EXCEPTION 'Simulation refund projection incomplete' USING ERRCODE='23514'; END IF;
 PERFORM simulation_refund_validate_budget(q.application_id);
 RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['simulation_refund_grants','simulation_refund_services'] LOOP
  EXECUTE format('CREATE TRIGGER simulation_refund_revoke BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_revoke_only()',t);
  EXECUTE format('CREATE TRIGGER simulation_refund_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['simulation_refund_events','simulation_refund_receipts'] LOOP
  EXECUTE format('CREATE TRIGGER simulation_refund_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER simulation_refund_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['simulation_refund_budgets','simulation_refund_requests'] LOOP
  EXECUTE format('CREATE TRIGGER simulation_refund_root BEFORE INSERT OR UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION simulation_refund_root()',t);
  EXECUTE format('CREATE TRIGGER simulation_refund_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE CONSTRAINT TRIGGER simulation_refund_complete AFTER INSERT OR UPDATE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION simulation_refund_complete()',t);
 END LOOP;
END; $$;
CREATE CONSTRAINT TRIGGER simulation_refund_event_complete AFTER INSERT ON simulation_refund_events
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION simulation_refund_complete();
