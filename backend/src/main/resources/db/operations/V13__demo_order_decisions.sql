-- Explicit demo operations enrollment; no authorities/data/default activation are seeded.
-- V1-V12 facts and their original no-work receipts are never reinterpreted.
CREATE TABLE operation_scopes (
 scope_id UUID PRIMARY KEY REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 payment_scope UUID NOT NULL UNIQUE REFERENCES settlement_scopes(id) ON DELETE RESTRICT,
 isolation_contract TEXT NOT NULL CHECK(isolation_contract='C1_DEMO_OPERATIONS_V1'),
 policy TEXT NOT NULL CHECK(policy='DEMO_WORK_1'), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at)
);
CREATE TABLE operation_grants (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES operation_scopes(scope_id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 employee_id UUID NOT NULL REFERENCES resources(id) ON DELETE RESTRICT,
 membership_event UUID NOT NULL REFERENCES resource_link_events(id) ON DELETE RESTRICT,
 capability TEXT NOT NULL CHECK(capability='ORDER'),issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
 approval_ref UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))
);
CREATE TABLE operation_orders (
 order_id UUID PRIMARY KEY REFERENCES checkout_orders(id) ON DELETE RESTRICT,
 scope_id UUID NOT NULL REFERENCES operation_scopes(scope_id) ON DELETE RESTRICT,
 application_id UUID NOT NULL UNIQUE REFERENCES settlement_applications(effect_id) ON DELETE RESTRICT,
 state TEXT NOT NULL CHECK(state IN ('ACCEPTED','REJECTED','REVIEW_REQUIRED')),
 version BIGINT NOT NULL CHECK(version=1),decision_actor UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 decision_grant UUID NOT NULL REFERENCES operation_grants(id) ON DELETE RESTRICT,
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 1 AND 500),
 disposition_id UUID REFERENCES settlement_commands(effect_id) ON DELETE RESTRICT,
 simulation BOOLEAN NOT NULL CHECK(simulation),UNIQUE(order_id,scope_id),
 CHECK((state='ACCEPTED' AND disposition_id IS NULL) OR (state<>'ACCEPTED' AND disposition_id IS NOT NULL))
);
CREATE TABLE operation_events (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES operation_scopes(scope_id) ON DELETE RESTRICT,
 order_id UUID NOT NULL REFERENCES checkout_orders(id) ON DELETE RESTRICT,
 operation TEXT NOT NULL CHECK(operation IN ('ACCEPT','REJECT')),actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 authority_id UUID NOT NULL REFERENCES operation_grants(id) ON DELETE RESTRICT,
 target_id UUID NOT NULL,version BIGINT NOT NULL CHECK(version>0),
 state TEXT NOT NULL,at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(at)),
 UNIQUE(id,scope_id,actor_id,operation),UNIQUE(target_id,version)
);
CREATE TABLE operation_receipts (
 scope_id UUID NOT NULL,actor_id UUID NOT NULL,operation TEXT NOT NULL,
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 body_mac TEXT NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'),event_id UUID NOT NULL UNIQUE,
 PRIMARY KEY(scope_id,actor_id,operation,key_mac),
 FOREIGN KEY(event_id,scope_id,actor_id,operation) REFERENCES operation_events(id,scope_id,actor_id,operation) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION operation_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE o operation_orders;a settlement_applications;c settlement_commands;
BEGIN
 SELECT * INTO STRICT o FROM operation_orders WHERE order_id=target;
 SELECT * INTO STRICT a FROM settlement_applications WHERE effect_id=o.application_id AND order_id=o.order_id;
 IF NOT EXISTS(SELECT 1 FROM operation_scopes s WHERE s.scope_id=o.scope_id AND s.payment_scope=a.scope_id AND a.checkout_scope=o.scope_id) OR
 NOT EXISTS(SELECT 1 FROM operation_events e WHERE e.order_id=o.order_id AND e.target_id=o.order_id AND e.version=o.version AND e.state=o.state AND e.actor_id=o.decision_actor AND e.authority_id=o.decision_grant AND e.operation=CASE o.state WHEN 'ACCEPTED' THEN 'ACCEPT' ELSE 'REJECT' END) THEN
 RAISE EXCEPTION 'Operation order decision incomplete' USING ERRCODE='23514';END IF;
 IF o.state='ACCEPTED' THEN
  IF NOT EXISTS(SELECT 1 FROM checkout_orders WHERE id=target AND state='PAID_PENDING_REVIEW') OR
   EXISTS(SELECT 1 FROM settlement_liabilities WHERE application_id=a.effect_id) OR
   EXISTS(SELECT 1 FROM settlement_incidents WHERE application_id=a.effect_id) OR
   a.physical_snapshot<>settlement_physical(target) THEN
   RAISE EXCEPTION 'Operation acceptance requires intact paid no-work source' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO STRICT c FROM settlement_commands WHERE effect_id=o.disposition_id AND order_id=target AND scope_id=a.scope_id;
  IF c.operation<>'DISPOSE_UNSTARTED_V1' OR (o.state='REJECTED' AND c.outcome<>'DISPOSED') OR (o.state='REVIEW_REQUIRED' AND c.outcome<>'REVIEW_REQUIRED') THEN
   RAISE EXCEPTION 'Operation rejection disposition mismatch' USING ERRCODE='23514';END IF;
 END IF;
END;$$;
CREATE FUNCTION operation_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e operation_events;
BEGIN
 IF TG_TABLE_NAME='operation_orders' THEN PERFORM operation_validate_order(NEW.order_id);RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM operation_events WHERE id=(CASE TG_TABLE_NAME WHEN 'operation_receipts' THEN to_jsonb(NEW)->>'event_id' ELSE to_jsonb(NEW)->>'id' END)::UUID;
 IF (SELECT count(*) FROM operation_receipts WHERE event_id=e.id)<>1 OR
 (SELECT count(*) FROM audit_events WHERE resource_type='OPERATION_EFFECT' AND resource_ref=e.id::TEXT AND action='OP_'||e.operation AND actor_ref=e.actor_id::TEXT AND outcome='SUCCESS')<>1 THEN
 RAISE EXCEPTION 'Operation event receipt audit incomplete' USING ERRCODE='23514';END IF;
 PERFORM operation_validate_order(e.order_id);RETURN NEW;
END;$$;
CREATE FUNCTION operation_checkout_fence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.state='REJECTED_UNSTARTED' AND EXISTS(SELECT 1 FROM operation_orders WHERE order_id=NEW.id AND state='ACCEPTED') THEN
 RAISE EXCEPTION 'Accepted operation requires its own cancellation protocol' USING ERRCODE='23514';END IF;
 RETURN NEW;
END;$$;
CREATE TRIGGER operation_checkout_fence BEFORE UPDATE ON checkout_orders FOR EACH ROW EXECUTE FUNCTION operation_checkout_fence();
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['operation_scopes','operation_orders','operation_events','operation_receipts'] LOOP
  EXECUTE format('CREATE TRIGGER operation_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER operation_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['operation_orders','operation_events','operation_receipts'] LOOP
  EXECUTE format('CREATE CONSTRAINT TRIGGER operation_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION operation_complete()',t);
 END LOOP;
END;$$;
CREATE TRIGGER operation_grant_revoke BEFORE UPDATE OR DELETE ON operation_grants FOR EACH ROW EXECUTE FUNCTION payment_revoke_only();
CREATE TRIGGER operation_grant_no_truncate BEFORE TRUNCATE ON operation_grants FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
