-- S-E: internal verified synthetic settlement + mandatory no-work disposition.
-- Forward only. No operational scope/source/grant/data/default activation is seeded.
CREATE TABLE settlement_scopes (
 id UUID PRIMARY KEY, checkout_scope UUID NOT NULL UNIQUE, fixture_ref UUID NOT NULL UNIQUE,
 isolation_contract TEXT NOT NULL CHECK(isolation_contract='SYNTHETIC_NO_EXECUTION_V11'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL,
 review_by TIMESTAMPTZ NOT NULL, approval_ref UUID NOT NULL,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND isfinite(review_by) AND valid_until>created_at AND review_by>created_at AND review_by<valid_until),
 FOREIGN KEY(id,checkout_scope) REFERENCES payment_scopes(id,checkout_scope) ON DELETE RESTRICT,
 UNIQUE(id,checkout_scope)
);
CREATE TABLE settlement_sources (
 scope_id UUID NOT NULL REFERENCES settlement_scopes(id) ON DELETE RESTRICT, source_key UUID NOT NULL,
 approval_ref UUID NOT NULL, PRIMARY KEY(scope_id,source_key),
 FOREIGN KEY(source_key,scope_id) REFERENCES payment_source_keys(id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE settlement_service_grants (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, checkout_scope UUID NOT NULL, service_id UUID NOT NULL,
 credential_mac TEXT NOT NULL CHECK(credential_mac ~ '^[a-f0-9]{128}$'), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL, revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at AND (revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))),
 FOREIGN KEY(scope_id,checkout_scope) REFERENCES settlement_scopes(id,checkout_scope) ON DELETE RESTRICT,
 FOREIGN KEY(service_id,checkout_scope) REFERENCES checkout_service_grants(service_id,scope_id) ON DELETE RESTRICT,
 UNIQUE(service_id,scope_id)
);
CREATE TABLE settlement_grants (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES settlement_scopes(id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 capability TEXT NOT NULL CHECK(capability='DISPOSE_UNSTARTED'), issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
 approval_ref UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL, revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at AND (revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at)))
);
CREATE TABLE settlement_commands (
 effect_id UUID PRIMARY KEY, scope_id UUID NOT NULL, checkout_scope UUID NOT NULL,
 order_id UUID, inbox_id UUID, authority_id UUID NOT NULL,
 operation TEXT NOT NULL CHECK(operation IN ('APPLY_V1','DISPOSE_UNSTARTED_V1')),
 outcome TEXT NOT NULL CHECK(outcome IN ('APPLIED','DISPOSED','REVIEW_REQUIRED')),
 reason TEXT NOT NULL CHECK(reason IN ('SYNTHETIC_PAYMENT_APPLIED','FINANCIAL_DISPOSITION_REQUIRED','UNDERPAID','OVERPAID','BAD_REFERENCE','WRONG_RECIPIENT','WRONG_CURRENCY','INVALID_AMOUNT','LATE_FUNDS','EXPIRED_ORDER','TIME_UNCERTAIN','SOURCE_UNKNOWN','REVERSAL_REVIEW','DUPLICATE_CONFLICT','HISTORICAL_SOURCE','UNSAFE_NO_WORK','SOURCE_CHANGED')),
 decision_at TIMESTAMPTZ NOT NULL CHECK(isfinite(decision_at)),
 FOREIGN KEY(scope_id,checkout_scope) REFERENCES settlement_scopes(id,checkout_scope) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,checkout_scope) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(inbox_id,scope_id) REFERENCES payment_inbox(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,checkout_scope) REFERENCES checkout_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(effect_id,scope_id)
);
CREATE TABLE settlement_applications (
 effect_id UUID PRIMARY KEY, scope_id UUID NOT NULL, checkout_scope UUID NOT NULL,
 order_id UUID NOT NULL UNIQUE, intent_id UUID NOT NULL, transaction_id UUID NOT NULL UNIQUE, inbox_id UUID NOT NULL UNIQUE, source_key UUID NOT NULL,
 amount_vnd BIGINT NOT NULL CHECK(amount_vnd>0), applied_at TIMESTAMPTZ NOT NULL CHECK(isfinite(applied_at)),
 no_work_fixture UUID NOT NULL, physical_snapshot JSONB NOT NULL CHECK(jsonb_typeof(physical_snapshot)='array'),
 FOREIGN KEY(effect_id,scope_id) REFERENCES settlement_commands(effect_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(scope_id,checkout_scope) REFERENCES settlement_scopes(id,checkout_scope) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,checkout_scope) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(intent_id,scope_id) REFERENCES payment_intents(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(inbox_id,scope_id,transaction_id) REFERENCES payment_inbox(id,scope_id,transaction_id) ON DELETE RESTRICT,
 FOREIGN KEY(scope_id,source_key) REFERENCES settlement_sources(scope_id,source_key) ON DELETE RESTRICT,
 UNIQUE(effect_id,scope_id)
);
CREATE TABLE settlement_liabilities (
 application_id UUID PRIMARY KEY, scope_id UUID NOT NULL, effect_id UUID NOT NULL UNIQUE,
 status TEXT NOT NULL CHECK(status='OPEN'), reason TEXT NOT NULL CHECK(reason='FINANCIAL_DISPOSITION_REQUIRED'),
 money_class TEXT NOT NULL CHECK(money_class='UNAPPLIED_SIMULATED'), amount_vnd BIGINT NOT NULL CHECK(amount_vnd>0),
 FOREIGN KEY(application_id,scope_id) REFERENCES settlement_applications(effect_id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES settlement_commands(effect_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE settlement_incidents (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, application_id UUID NOT NULL, inbox_id UUID,
 command_id UUID, reason TEXT NOT NULL CHECK(reason IN ('SOURCE_REOBSERVATION','UNSAFE_NO_WORK','SOURCE_CHANGED','REVERSAL_REVIEW')),
 observed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(observed_at)),
 FOREIGN KEY(application_id,scope_id) REFERENCES settlement_applications(effect_id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(inbox_id,scope_id) REFERENCES payment_inbox(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(command_id,scope_id) REFERENCES settlement_commands(effect_id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 CHECK(num_nonnulls(inbox_id,command_id)=1), UNIQUE(inbox_id), UNIQUE(command_id)
);
CREATE INDEX ix_settlement_commands_scope ON settlement_commands(scope_id,decision_at);
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['settlement_scopes','settlement_sources','settlement_commands','settlement_applications','settlement_liabilities','settlement_incidents'] LOOP
  EXECUTE format('CREATE TRIGGER settlement_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER settlement_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['settlement_service_grants','settlement_grants'] LOOP
  EXECUTE format('CREATE TRIGGER settlement_revoke BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_revoke_only()',t);
  EXECUTE format('CREATE TRIGGER settlement_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
END; $$;
-- V9 CHECKs are an explicit, asserted compatibility boundary. Validate every expected
-- name/definition before dropping any; unrelated checks (including cart_version) remain.
DO $$ DECLARE c RECORD; actual TEXT; BEGIN
 FOR c IN SELECT * FROM (VALUES
   ('checkout_effects'::regclass,'checkout_effects_check',$definition$CHECK (((((kind)::text = 'ORDER_EXPIRED'::text) AND ((actor_ref)::text = 'SYSTEM'::text) AND (service_id IS NOT NULL)) OR (((kind)::text <> 'ORDER_EXPIRED'::text) AND ((actor_ref)::text ~ '^[a-f0-9-]{36}$'::text) AND (service_id IS NULL))))$definition$),
   ('checkout_effects'::regclass,'checkout_effects_kind_check',$definition$CHECK (((kind)::text = ANY ((ARRAY['PLAN_PUBLISHED'::character varying, 'PLAN_REVOKED'::character varying, 'ORDER_ADMITTED'::character varying, 'ORDER_EXPIRED'::character varying])::text[])))$definition$),
   ('checkout_order_events'::regclass,'checkout_order_events_check',$definition$CHECK ((((version = 0) AND ((state)::text = 'AWAITING_PAYMENT'::text)) OR ((version = 1) AND ((state)::text = 'EXPIRED'::text))))$definition$),
   ('checkout_order_events'::regclass,'checkout_order_events_version_check',$definition$CHECK ((version = ANY (ARRAY[(0)::bigint, (1)::bigint])))$definition$),
   ('checkout_orders'::regclass,'checkout_orders_check3',$definition$CHECK (((((state)::text = 'AWAITING_PAYMENT'::text) AND (version = 0)) OR (((state)::text = 'EXPIRED'::text) AND (version = 1))))$definition$),
   ('checkout_orders'::regclass,'checkout_orders_state_check',$definition$CHECK (((state)::text = ANY ((ARRAY['AWAITING_PAYMENT'::character varying, 'EXPIRED'::character varying])::text[])))$definition$),
   ('checkout_orders'::regclass,'checkout_orders_version_check',$definition$CHECK ((version = ANY (ARRAY[(0)::bigint, (1)::bigint])))$definition$)
 ) AS expected(table_id,constraint_name,definition) LOOP
  SELECT pg_get_constraintdef(oid) INTO actual FROM pg_constraint
   WHERE conrelid=c.table_id AND conname=c.constraint_name AND contype='c'
    AND convalidated AND NOT connoinherit;
  IF actual IS DISTINCT FROM c.definition THEN
   RAISE EXCEPTION 'Unexpected legacy checkout CHECK %.%: %',c.table_id,c.constraint_name,actual USING ERRCODE='23514';
  END IF;
 END LOOP;
END; $$;
ALTER TABLE checkout_orders DROP CONSTRAINT checkout_orders_check3, DROP CONSTRAINT checkout_orders_state_check, DROP CONSTRAINT checkout_orders_version_check;
ALTER TABLE checkout_order_events DROP CONSTRAINT checkout_order_events_check, DROP CONSTRAINT checkout_order_events_version_check;
ALTER TABLE checkout_effects DROP CONSTRAINT checkout_effects_check, DROP CONSTRAINT checkout_effects_kind_check;
ALTER TABLE checkout_orders ADD CONSTRAINT checkout_orders_state_version_check CHECK((state='AWAITING_PAYMENT' AND version=0) OR (state IN ('EXPIRED','PAID_PENDING_REVIEW') AND version=1) OR (state='REJECTED_UNSTARTED' AND version=2));
ALTER TABLE checkout_order_events ADD CONSTRAINT checkout_order_events_state_version_check CHECK((state='AWAITING_PAYMENT' AND version=0) OR (state IN ('EXPIRED','PAID_PENDING_REVIEW') AND version=1) OR (state='REJECTED_UNSTARTED' AND version=2));
ALTER TABLE checkout_effects ADD CONSTRAINT checkout_effects_kind_check CHECK(kind IN ('PLAN_PUBLISHED','PLAN_REVOKED','ORDER_ADMITTED','ORDER_EXPIRED','ORDER_SETTLED','ORDER_DISPOSED','SETTLEMENT_REVIEW'));
ALTER TABLE checkout_effects ADD CONSTRAINT checkout_effects_actor_kind_check CHECK(
 (kind IN ('ORDER_EXPIRED','ORDER_SETTLED') AND actor_ref='SYSTEM' AND service_id IS NOT NULL) OR
 (kind IN ('PLAN_PUBLISHED','PLAN_REVOKED','ORDER_ADMITTED','ORDER_DISPOSED') AND actor_ref ~ '^[a-f0-9-]{36}$' AND service_id IS NULL) OR
 (kind='SETTLEMENT_REVIEW' AND ((actor_ref='SYSTEM' AND service_id IS NOT NULL) OR (actor_ref ~ '^[a-f0-9-]{36}$' AND service_id IS NULL))));
-- Physical comparison deliberately excludes reservation counters/versions. Releasing a commitment is not a CREDIT.
CREATE FUNCTION settlement_physical(target UUID) RETURNS JSONB LANGUAGE sql STABLE AS $$
 SELECT coalesce(jsonb_agg(x ORDER BY x->>'lot'), '[]'::JSONB) FROM (
 SELECT jsonb_build_object('lot',b.lot_id,'onHand',b.on_hand,'movements',
  (SELECT coalesce(jsonb_agg(to_jsonb(m) ORDER BY m.id),'[]'::JSONB) FROM inventory_movements m WHERE m.lot_id=b.lot_id)) x
 FROM inventory_balances b WHERE b.lot_id IN (SELECT lot_id FROM checkout_stock_allocations WHERE order_id=target)) q;
$$;
-- Any new source observation after application is an incident, not implicit undo/release/refund.
-- Its FK parents are immutable inbox/application rows; it never locks Order/Users/I/R after Payment.
CREATE FUNCTION settlement_source_incident() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO settlement_incidents(id,scope_id,application_id,inbox_id,reason)
 SELECT gen_random_uuid(),a.scope_id,a.effect_id,NEW.id,'SOURCE_REOBSERVATION' FROM settlement_applications a
 WHERE a.transaction_id=NEW.transaction_id AND a.scope_id=NEW.scope_id;
 RETURN NEW;
END; $$;
CREATE TRIGGER settlement_source_incident AFTER INSERT ON payment_inbox FOR EACH ROW EXECUTE FUNCTION settlement_source_incident();

CREATE OR REPLACE FUNCTION checkout_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Checkout root history retained' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='checkout_orders' THEN
  IF NOT ((OLD.state='AWAITING_PAYMENT' AND NEW.state IN ('EXPIRED','PAID_PENDING_REVIEW')) OR (OLD.state='PAID_PENDING_REVIEW' AND NEW.state='REJECTED_UNSTARTED')) OR NEW.version<>OLD.version+1 OR
     (to_jsonb(NEW)-ARRAY['state','version']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version']) THEN
   RAISE EXCEPTION 'Illegal checkout order transition' USING ERRCODE='23514'; END IF;
 ELSE
  IF NEW.revision<>OLD.revision+1 OR (to_jsonb(NEW)-ARRAY['revision','active_plan']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['revision','active_plan']) THEN
   RAISE EXCEPTION 'Checkout scope binding immutable' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;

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
END; $$;

CREATE OR REPLACE FUNCTION checkout_occupancy_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM checkout_resource_bases b JOIN checkout_effects e ON e.id=NEW.effect_id
  JOIN resource_occupancy_versions v ON v.id=NEW.version_id
  WHERE b.resource_id=NEW.resource_id AND v.resource_id=b.resource_id AND v.scope_id=b.resource_scope AND v.evidence_ref=e.id
   AND e.scope_id=b.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_DISPOSED') AND EXISTS(
    SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=e.target_id AND a.resource_id=b.resource_id AND a.scope_id=e.scope_id)) THEN
  RAISE EXCEPTION 'Checkout occupancy publication/effect binding mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;

CREATE FUNCTION settlement_safe_stock(target UUID) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT NOT EXISTS(SELECT 1 FROM checkout_stock_allocations a
 LEFT JOIN inventory_balances b ON b.lot_id=a.lot_id LEFT JOIN inventory_lots l ON l.id=a.lot_id
 LEFT JOIN inventory_source_lines s ON s.id=l.source_line_id LEFT JOIN inventory_qc q ON q.lot_id=a.lot_id
 LEFT JOIN inventory_qc_events e ON e.id=q.event_id WHERE a.order_id=target AND
 (b.lot_id IS NULL OR e.id IS NULL OR b.frozen OR e.outcome<>'ACCEPTED' OR e.valid_until IS NULL OR e.valid_until<=a.required_until OR s.expires_at IS NULL OR s.expires_at<=a.required_until))
 AND NOT EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=target AND r.frozen);
$$;
CREATE FUNCTION settlement_validate_effect(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE c settlement_commands; e checkout_effects; a settlement_applications; p payment_intents; i payment_inbox; sc settlement_scopes;
BEGIN
 SELECT * INTO STRICT c FROM settlement_commands WHERE effect_id=target;
 SELECT * INTO STRICT e FROM checkout_effects WHERE id=target;
 SELECT * INTO STRICT sc FROM settlement_scopes WHERE id=c.scope_id AND checkout_scope=c.checkout_scope;
 IF e.scope_id<>c.checkout_scope OR e.completed_at<>c.decision_at OR c.decision_at<sc.created_at OR (c.operation='APPLY_V1' AND c.decision_at>=sc.valid_until) OR
  e.kind<>(CASE c.outcome WHEN 'APPLIED' THEN 'ORDER_SETTLED' WHEN 'DISPOSED' THEN 'ORDER_DISPOSED' ELSE 'SETTLEMENT_REVIEW' END) OR
  e.target_id IS DISTINCT FROM coalesce(c.order_id,c.inbox_id) THEN RAISE EXCEPTION 'Settlement effect binding mismatch' USING ERRCODE='23514'; END IF;
 IF c.outcome IN ('APPLIED','DISPOSED') AND (NOT settlement_safe_stock(c.order_id) OR e.result_version<>(CASE c.outcome WHEN 'APPLIED' THEN 1 ELSE 2 END)) THEN
  RAISE EXCEPTION 'Unsafe settlement/disposition stock/resource or event version' USING ERRCODE='23514'; END IF;
 IF c.operation='APPLY_V1' THEN
  IF e.actor_ref<>'SYSTEM' OR NOT EXISTS(SELECT 1 FROM settlement_service_grants g WHERE g.id=c.authority_id AND g.scope_id=c.scope_id AND g.checkout_scope=c.checkout_scope AND g.service_id=e.service_id AND g.created_at<=c.decision_at AND g.valid_until>c.decision_at AND (g.revoked_at IS NULL OR g.revoked_at>c.decision_at)) THEN RAISE EXCEPTION 'Settlement machine authority missing' USING ERRCODE='23514'; END IF;
 ELSE
  IF e.actor_ref='SYSTEM' OR NOT EXISTS(SELECT 1 FROM settlement_grants g JOIN users u ON u.id=g.subject_id WHERE g.id=c.authority_id AND g.scope_id=c.scope_id AND g.subject_id::TEXT=e.actor_ref AND u.security_epoch=g.issued_epoch AND u.status='ACTIVE' AND g.created_at<=c.decision_at AND g.valid_until>c.decision_at AND (g.revoked_at IS NULL OR g.revoked_at>c.decision_at)) THEN RAISE EXCEPTION 'Disposition authority missing' USING ERRCODE='23514'; END IF;
 END IF;
 IF c.outcome='APPLIED' THEN
  SELECT * INTO STRICT a FROM settlement_applications WHERE effect_id=c.effect_id;
  SELECT * INTO STRICT p FROM payment_intents WHERE id=a.intent_id AND scope_id=a.scope_id AND order_id=a.order_id;
  SELECT * INTO STRICT i FROM payment_inbox WHERE id=a.inbox_id AND scope_id=a.scope_id AND transaction_id=a.transaction_id;
  IF c.operation<>'APPLY_V1' OR c.reason<>'SYNTHETIC_PAYMENT_APPLIED' OR c.inbox_id IS DISTINCT FROM i.id OR c.order_id IS DISTINCT FROM a.order_id OR a.applied_at<>c.decision_at OR a.amount_vnd<>p.amount_vnd OR a.no_work_fixture<>sc.fixture_ref OR a.physical_snapshot<>settlement_physical(a.order_id) OR
   NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=a.order_id AND version=1 AND state='PAID_PENDING_REVIEW' AND effect_id=e.id) OR
   NOT EXISTS(SELECT 1 FROM payment_processing WHERE inbox_id=i.id AND scope_id=a.scope_id) OR
   NOT EXISTS(SELECT 1 FROM payment_financial_facts WHERE transaction_id=a.transaction_id AND kind='REPORTED_CREDIT' AND amount_vnd=a.amount_vnd AND currency='VND') OR
   NOT EXISTS(SELECT 1 FROM payment_deliveries WHERE inbox_id=i.id AND outcome='RECORDED' AND scope_id=a.scope_id) OR
   NOT EXISTS(SELECT 1 FROM payment_source_keys WHERE id=a.source_key AND id=i.source_key AND scope_id=a.scope_id AND created_at<=a.applied_at AND valid_until>a.applied_at AND revoked_at IS NULL) OR
   i.payload->>'contract'<>'SIMULATED:1' OR i.payload->>'status'<>'POSTED' OR i.payload->>'currency'<>'VND' OR i.payload->>'amount'<>a.amount_vnd::TEXT OR i.payload->>'reference'<>p.transfer_reference OR
   i.payload->>'recipient'<>(SELECT recipient FROM payment_scopes WHERE id=a.scope_id) OR
   i.observed_at<sc.created_at OR i.observed_at<p.created_at OR i.observed_at>a.applied_at OR a.applied_at>=p.expires_at OR
   i.payload->>'postedAt' IS NULL OR (i.payload->>'postedAt')::TIMESTAMPTZ<p.created_at OR (i.payload->>'postedAt')::TIMESTAMPTZ>i.observed_at OR
   EXISTS(SELECT 1 FROM payment_inbox other WHERE other.transaction_id=a.transaction_id AND (other.payload->>'status'<>'POSTED' OR (other.payload-ARRAY['eventId','revision','postedAt']) IS DISTINCT FROM (i.payload-ARRAY['eventId','revision','postedAt']))) OR
   EXISTS(SELECT 1 FROM payment_cases pc JOIN payment_case_events ce ON ce.case_id=pc.id WHERE pc.transaction_id=a.transaction_id AND ce.reason IN ('TAMPER','DUPLICATE_CONFLICT','REVERSAL_REVIEW')) THEN
   RAISE EXCEPTION 'Synthetic witness incomplete or unsafe' USING ERRCODE='23514'; END IF;
 ELSIF c.outcome='DISPOSED' THEN
  SELECT * INTO STRICT a FROM settlement_applications WHERE order_id=c.order_id AND scope_id=c.scope_id;
  IF c.operation<>'DISPOSE_UNSTARTED_V1' OR c.reason<>'FINANCIAL_DISPOSITION_REQUIRED' OR a.no_work_fixture<>sc.fixture_ref OR a.physical_snapshot<>settlement_physical(a.order_id) OR
   EXISTS(SELECT 1 FROM settlement_incidents WHERE application_id=a.effect_id) OR
   EXISTS(SELECT 1 FROM payment_cases pc JOIN payment_case_events ce ON ce.case_id=pc.id WHERE pc.transaction_id=a.transaction_id AND ce.reason IN ('TAMPER','DUPLICATE_CONFLICT','REVERSAL_REVIEW')) OR
   NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=a.order_id AND version=2 AND state='REJECTED_UNSTARTED' AND effect_id=e.id) OR
   NOT EXISTS(SELECT 1 FROM settlement_liabilities WHERE application_id=a.effect_id AND effect_id=e.id AND scope_id=a.scope_id AND amount_vnd=a.amount_vnd) THEN RAISE EXCEPTION 'Unstarted disposition incomplete or unsafe' USING ERRCODE='23514'; END IF;
 ELSE
  IF EXISTS(SELECT 1 FROM settlement_applications WHERE effect_id=c.effect_id) OR EXISTS(SELECT 1 FROM checkout_order_events WHERE effect_id=c.effect_id) OR EXISTS(SELECT 1 FROM settlement_liabilities WHERE effect_id=c.effect_id) THEN RAISE EXCEPTION 'Review cannot settle or release' USING ERRCODE='23514'; END IF;
 END IF;
END; $$;

CREATE OR REPLACE FUNCTION checkout_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; e checkout_effects; o checkout_orders;
BEGIN
 IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
 ELSIF TG_TABLE_NAME='checkout_effects' THEN target=NEW.id; ELSE target=NEW.effect_id; END IF;
 SELECT * INTO STRICT e FROM checkout_effects WHERE id=target;
 IF e.completed_at>clock_timestamp() THEN RAISE EXCEPTION 'Checkout effect cannot be future dated' USING ERRCODE='23514'; END IF;
 IF (SELECT count(*) FROM checkout_receipts WHERE effect_id=target)<>1 OR
 (SELECT count(*) FROM audit_events WHERE resource_type='CHECKOUT_EFFECT' AND resource_ref=target::TEXT)<>1 OR
 NOT EXISTS(SELECT 1 FROM audit_events WHERE resource_type='CHECKOUT_EFFECT' AND resource_ref=target::TEXT AND outcome='SUCCESS' AND action='C1_'||e.kind AND actor_ref=e.actor_ref) THEN
 RAISE EXCEPTION 'Checkout effect requires one receipt and typed SUCCESS audit' USING ERRCODE='23514'; END IF;
 IF e.kind IN ('ORDER_SETTLED','ORDER_DISPOSED','SETTLEMENT_REVIEW') THEN
  PERFORM settlement_validate_effect(e.id);
  IF e.kind<>'SETTLEMENT_REVIEW' THEN PERFORM checkout_validate_order(e.target_id); END IF;
 ELSIF e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED') THEN
  SELECT * INTO STRICT o FROM checkout_orders WHERE id=e.target_id AND scope_id=e.scope_id;
  IF NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=o.id AND effect_id=e.id AND version=e.result_version AND version=CASE WHEN e.kind='ORDER_ADMITTED' THEN 0 ELSE 1 END) THEN
   RAISE EXCEPTION 'Checkout event/effect mismatch' USING ERRCODE='23514'; END IF;
  IF (e.kind='ORDER_ADMITTED' AND (e.actor_ref<>o.owner_id::TEXT OR e.completed_at<>o.created_at)) OR
     (e.kind='ORDER_EXPIRED' AND e.completed_at<o.expires_at) THEN
   RAISE EXCEPTION 'Checkout effect chronology/owner mismatch' USING ERRCODE='23514'; END IF;
  PERFORM checkout_validate_order(o.id);
 ELSIF e.kind='PLAN_PUBLISHED' AND NOT EXISTS(SELECT 1 FROM checkout_plan_versions WHERE effect_id=e.id AND id=e.target_id AND scope_id=e.scope_id AND revision=e.result_version AND publisher_id::TEXT=e.actor_ref) THEN
  RAISE EXCEPTION 'Checkout publication incomplete' USING ERRCODE='23514';
 ELSIF e.kind='PLAN_REVOKED' AND NOT EXISTS(SELECT 1 FROM checkout_scopes WHERE id=e.target_id AND id=e.scope_id AND revision=e.result_version AND active_plan IS NULL) THEN
  RAISE EXCEPTION 'Checkout revocation incomplete' USING ERRCODE='23514';
 END IF; RETURN NEW;
END; $$;
CREATE FUNCTION settlement_case_incident() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.reason IN ('TAMPER','DUPLICATE_CONFLICT','REVERSAL_REVIEW') AND NEW.inbox_id IS NOT NULL THEN
 INSERT INTO settlement_incidents(id,scope_id,application_id,inbox_id,reason)
 SELECT gen_random_uuid(),a.scope_id,a.effect_id,NEW.inbox_id,'SOURCE_REOBSERVATION' FROM payment_cases c JOIN settlement_applications a ON a.transaction_id=c.transaction_id AND a.scope_id=c.scope_id WHERE c.id=NEW.case_id ON CONFLICT DO NOTHING;
 END IF; RETURN NEW; END; $$;
CREATE TRIGGER settlement_case_incident AFTER INSERT ON payment_case_events FOR EACH ROW EXECUTE FUNCTION settlement_case_incident();
CREATE FUNCTION settlement_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 PERFORM settlement_validate_effect(NEW.effect_id); RETURN NEW; END; $$;
DO $$ DECLARE t TEXT; BEGIN FOREACH t IN ARRAY ARRAY['settlement_commands','settlement_applications','settlement_liabilities'] LOOP
 EXECUTE format('CREATE CONSTRAINT TRIGGER settlement_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION settlement_complete()',t);
END LOOP; END; $$;
-- Quiesced upgrade: reject unsupported historical projections atomically, never repair/delete them.
DO $$ DECLARE target UUID; BEGIN
 FOR target IN SELECT id FROM checkout_orders ORDER BY id LOOP PERFORM checkout_validate_order(target); END LOOP;
 FOR target IN SELECT resource_id FROM checkout_resource_bases ORDER BY resource_id LOOP PERFORM checkout_validate_resource(target); END LOOP;
END; $$;
