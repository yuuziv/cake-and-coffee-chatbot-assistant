-- C1-E P01/P02 pickup only; no scopes, source, people, keys, privileges or activation seeded.
CREATE TABLE checkout_scopes (
 id UUID PRIMARY KEY, inventory_scope UUID NOT NULL UNIQUE REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
 resource_scope UUID NOT NULL UNIQUE REFERENCES resource_scopes(id) ON DELETE RESTRICT,
 revision BIGINT NOT NULL DEFAULT 0 CHECK(revision>=0), active_plan UUID,
 UNIQUE(id,inventory_scope), UNIQUE(id,resource_scope)
);
CREATE TABLE checkout_grants (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 capability VARCHAR(24) NOT NULL CHECK(capability IN ('PLAN_PUBLISH','ADMIT')),
 issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
 CHECK(valid_until>created_at)
);
CREATE TABLE checkout_service_grants (
 service_id UUID NOT NULL, scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 credential_mac CHAR(128) NOT NULL CHECK(credential_mac ~ '^[a-f0-9]{128}$'), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
 PRIMARY KEY(service_id,scope_id), CHECK(valid_until>created_at)
);
CREATE TABLE checkout_effects (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 kind VARCHAR(24) NOT NULL CHECK(kind IN ('PLAN_PUBLISHED','PLAN_REVOKED','ORDER_ADMITTED','ORDER_EXPIRED')),
 actor_ref VARCHAR(40) NOT NULL, service_id UUID, target_id UUID NOT NULL,
 completed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(completed_at)), result_version BIGINT NOT NULL CHECK(result_version>=0),
 CHECK((kind='ORDER_EXPIRED' AND actor_ref='SYSTEM' AND service_id IS NOT NULL) OR
       (kind<>'ORDER_EXPIRED' AND actor_ref ~ '^[a-f0-9-]{36}$' AND service_id IS NULL)),
 FOREIGN KEY(service_id,scope_id) REFERENCES checkout_service_grants(service_id,scope_id) ON DELETE RESTRICT,
 UNIQUE(id,scope_id), UNIQUE(id,scope_id,kind,actor_ref)
);
CREATE TABLE checkout_receipts (
 scope_id UUID NOT NULL, actor_ref VARCHAR(40) NOT NULL, kind VARCHAR(24) NOT NULL,
 key_mac CHAR(128) NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'), key_check CHAR(128) NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 request_mac CHAR(128) NOT NULL CHECK(request_mac ~ '^[a-f0-9]{128}$'), body_check CHAR(128) NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'), effect_id UUID NOT NULL UNIQUE,
 PRIMARY KEY(scope_id,actor_ref,kind,key_mac),
 FOREIGN KEY(effect_id,scope_id,kind,actor_ref) REFERENCES checkout_effects(id,scope_id,kind,actor_ref) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE checkout_plan_versions (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, revision BIGINT NOT NULL CHECK(revision>0),
 publisher_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 payload JSONB NOT NULL CHECK(jsonb_typeof(payload)='object'), digest CHAR(128) NOT NULL CHECK(digest ~ '^[a-f0-9]{128}$'),
 effect_id UUID NOT NULL UNIQUE, component_count SMALLINT NOT NULL CHECK(component_count BETWEEN 2 AND 101), UNIQUE(id,scope_id), UNIQUE(scope_id,revision),
 FOREIGN KEY(effect_id,scope_id) REFERENCES checkout_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE checkout_evidence_components (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 kind VARCHAR(8) NOT NULL CHECK(kind IN ('PLAN','POLICY')), payload JSONB NOT NULL CHECK(jsonb_typeof(payload)='object'), UNIQUE(id,scope_id)
);
CREATE TABLE checkout_plan_components (
 publication_id UUID NOT NULL, scope_id UUID NOT NULL, component_id UUID NOT NULL,
 PRIMARY KEY(publication_id,component_id),
 FOREIGN KEY(publication_id,scope_id) REFERENCES checkout_plan_versions(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(component_id,scope_id) REFERENCES checkout_evidence_components(id,scope_id) ON DELETE RESTRICT
);
ALTER TABLE checkout_scopes ADD CONSTRAINT fk_checkout_plan FOREIGN KEY(active_plan,id)
 REFERENCES checkout_plan_versions(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE checkout_orders (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 cart_id UUID NOT NULL REFERENCES carts(id) ON DELETE RESTRICT, cart_version BIGINT NOT NULL CHECK(cart_version>=0),
 plan_id UUID NOT NULL, consent_digest CHAR(128) NOT NULL CHECK(consent_digest ~ '^[a-f0-9]{128}$'),
 amount_vnd BIGINT NOT NULL CHECK(amount_vnd>=0), item_count SMALLINT NOT NULL CHECK(item_count BETWEEN 1 AND 20),
 state VARCHAR(24) NOT NULL CHECK(state IN ('AWAITING_PAYMENT','EXPIRED')), version BIGINT NOT NULL DEFAULT 0 CHECK(version IN (0,1)),
 created_at TIMESTAMPTZ NOT NULL CHECK(isfinite(created_at)), expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at) AND expires_at=created_at+interval '30 minutes'),
 window_from TIMESTAMPTZ NOT NULL CHECK(isfinite(window_from)), window_until TIMESTAMPTZ NOT NULL CHECK(isfinite(window_until) AND window_until=window_from+interval '30 minutes'),
 consent_snapshot JSONB NOT NULL CHECK(jsonb_typeof(consent_snapshot)='object'),
 stock_count SMALLINT NOT NULL CHECK(stock_count BETWEEN 1 AND 1000), resource_count SMALLINT NOT NULL CHECK(resource_count BETWEEN 1 AND 1000),
 UNIQUE(cart_id,cart_version), UNIQUE(id,scope_id), FOREIGN KEY(plan_id,scope_id) REFERENCES checkout_plan_versions(id,scope_id) ON DELETE RESTRICT,
 CHECK(window_from>=expires_at),
 CHECK((state='AWAITING_PAYMENT' AND version=0) OR (state='EXPIRED' AND version=1))
);
CREATE INDEX ix_checkout_due ON checkout_orders(scope_id,expires_at,id) WHERE state='AWAITING_PAYMENT';
CREATE INDEX ix_checkout_owner ON checkout_orders(owner_id,created_at,id);
CREATE TABLE checkout_order_items (
 id UUID PRIMARY KEY, order_id UUID NOT NULL REFERENCES checkout_orders(id) ON DELETE RESTRICT,
 variant_id UUID NOT NULL REFERENCES product_variants(id) ON DELETE RESTRICT,
 recipe_version_id UUID REFERENCES recipe_versions(id) ON DELETE RESTRICT,
 quantity SMALLINT NOT NULL CHECK(quantity BETWEEN 1 AND 10), unit_vnd BIGINT NOT NULL CHECK(unit_vnd>=0),
 line_vnd BIGINT NOT NULL CHECK(line_vnd>=0 AND line_vnd::NUMERIC=quantity::NUMERIC*unit_vnd::NUMERIC),
 snapshot JSONB NOT NULL CHECK(jsonb_typeof(snapshot)='object'), UNIQUE(id,order_id)
);
CREATE TABLE checkout_order_events (
 order_id UUID NOT NULL, scope_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version IN (0,1)),
 state VARCHAR(24) NOT NULL CHECK((version=0 AND state='AWAITING_PAYMENT') OR (version=1 AND state='EXPIRED')),
 effect_id UUID NOT NULL UNIQUE, PRIMARY KEY(order_id,version),
 FOREIGN KEY(order_id,scope_id) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES checkout_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE checkout_stock_allocations (
 id UUID PRIMARY KEY, order_id UUID NOT NULL, scope_id UUID NOT NULL, inventory_scope UUID NOT NULL,
 lot_id UUID NOT NULL, unit_id UUID NOT NULL REFERENCES measurement_units(id) ON DELETE RESTRICT,
 quantity NUMERIC NOT NULL CHECK(quantity>0 AND quantity<=999999999999999999.999999 AND scale(quantity)<=6),
 required_until TIMESTAMPTZ NOT NULL CHECK(isfinite(required_until)),
 FOREIGN KEY(order_id,scope_id) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(scope_id,inventory_scope) REFERENCES checkout_scopes(id,inventory_scope) ON DELETE RESTRICT,
 FOREIGN KEY(lot_id,inventory_scope) REFERENCES inventory_lots(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(order_id,lot_id,required_until)
);
CREATE TABLE checkout_resource_allocations (
 id UUID PRIMARY KEY, order_id UUID NOT NULL, scope_id UUID NOT NULL, resource_scope UUID NOT NULL,
 resource_id UUID NOT NULL, job_ref VARCHAR(160) NOT NULL, need_id UUID NOT NULL,
 start_at TIMESTAMPTZ NOT NULL CHECK(isfinite(start_at)), end_at TIMESTAMPTZ NOT NULL CHECK(isfinite(end_at) AND end_at>start_at),
 units SMALLINT NOT NULL CHECK(units BETWEEN 1 AND 1000), skills JSONB NOT NULL CHECK(jsonb_typeof(skills)='array'),
 FOREIGN KEY(order_id,scope_id) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(scope_id,resource_scope) REFERENCES checkout_scopes(id,resource_scope) ON DELETE RESTRICT,
 FOREIGN KEY(resource_id,resource_scope) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(order_id,job_ref,need_id)
);
CREATE TABLE checkout_resource_bases (
 resource_id UUID PRIMARY KEY, scope_id UUID NOT NULL, resource_scope UUID NOT NULL, version_id UUID NOT NULL,
 FOREIGN KEY(scope_id,resource_scope) REFERENCES checkout_scopes(id,resource_scope) ON DELETE RESTRICT,
 FOREIGN KEY(version_id) REFERENCES resource_occupancy_versions(id) ON DELETE RESTRICT
);
CREATE TABLE checkout_occupancy_publications (
 version_id UUID PRIMARY KEY REFERENCES resource_occupancy_versions(id) ON DELETE RESTRICT,
 resource_id UUID NOT NULL REFERENCES checkout_resource_bases(resource_id) ON DELETE RESTRICT,
 effect_id UUID NOT NULL REFERENCES checkout_effects(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION checkout_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Checkout history immutable' USING ERRCODE='23514'; END; $$;
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['checkout_evidence_components','checkout_plan_components','checkout_effects','checkout_receipts','checkout_plan_versions','checkout_order_items','checkout_order_events','checkout_stock_allocations','checkout_resource_allocations','checkout_resource_bases','checkout_occupancy_publications'] LOOP
  EXECUTE format('CREATE TRIGGER checkout_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION checkout_immutable()',t);
  EXECUTE format('CREATE TRIGGER checkout_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION checkout_immutable()',t);
 END LOOP;
END; $$;
CREATE FUNCTION checkout_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Checkout root history retained' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='checkout_orders' THEN
  IF OLD.state<>'AWAITING_PAYMENT' OR NEW.state<>'EXPIRED' OR NEW.version<>OLD.version+1 OR
     (to_jsonb(NEW)-ARRAY['state','version']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version']) THEN
   RAISE EXCEPTION 'Illegal checkout order transition' USING ERRCODE='23514'; END IF;
 ELSE
  IF NEW.revision<>OLD.revision+1 OR (to_jsonb(NEW)-ARRAY['revision','active_plan']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['revision','active_plan']) THEN
   RAISE EXCEPTION 'Checkout scope binding immutable' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER checkout_order_root BEFORE UPDATE OR DELETE ON checkout_orders FOR EACH ROW EXECUTE FUNCTION checkout_root();
CREATE TRIGGER checkout_scope_root BEFORE UPDATE OR DELETE ON checkout_scopes FOR EACH ROW EXECUTE FUNCTION checkout_root();
CREATE TRIGGER checkout_orders_no_truncate BEFORE TRUNCATE ON checkout_orders FOR EACH STATEMENT EXECUTE FUNCTION checkout_immutable();
CREATE TRIGGER checkout_scopes_no_truncate BEFORE TRUNCATE ON checkout_scopes FOR EACH STATEMENT EXECUTE FUNCTION checkout_immutable();
CREATE FUNCTION checkout_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF TG_OP<>'UPDATE' OR OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR
 (to_jsonb(NEW)-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'revoked_at') THEN
 RAISE EXCEPTION 'Only checkout grant revocation allowed' USING ERRCODE='23514'; END IF; RETURN NEW; END; $$;
DO $$ DECLARE t TEXT; BEGIN FOREACH t IN ARRAY ARRAY['checkout_grants','checkout_service_grants'] LOOP
 EXECUTE format('CREATE TRIGGER checkout_grant_revoke BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION checkout_revoke_only()',t);
 EXECUTE format('CREATE TRIGGER checkout_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION checkout_immutable()',t);
END LOOP; END; $$;
CREATE FUNCTION checkout_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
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
 FOR lot IN SELECT DISTINCT lot_id FROM checkout_stock_allocations WHERE order_id=target LOOP
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>0 OR b.held<>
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
CREATE FUNCTION checkout_complete() RETURNS trigger LANGUAGE plpgsql AS $$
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
 IF e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED') THEN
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
CREATE CONSTRAINT TRIGGER checkout_effect_complete AFTER INSERT ON checkout_effects DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_complete();
CREATE CONSTRAINT TRIGGER checkout_receipt_complete AFTER INSERT ON checkout_receipts DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_complete();
CREATE CONSTRAINT TRIGGER checkout_audit_complete AFTER INSERT ON audit_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN(NEW.resource_type='CHECKOUT_EFFECT') EXECUTE FUNCTION checkout_complete();
CREATE FUNCTION checkout_order_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN PERFORM checkout_validate_order(CASE WHEN TG_TABLE_NAME='checkout_orders' THEN (to_jsonb(NEW)->>'id')::UUID ELSE (to_jsonb(NEW)->>'order_id')::UUID END); RETURN NEW; END; $$;
DO $$ DECLARE t TEXT; BEGIN FOREACH t IN ARRAY ARRAY['checkout_orders','checkout_order_items','checkout_order_events','checkout_stock_allocations','checkout_resource_allocations'] LOOP
 EXECUTE format('CREATE CONSTRAINT TRIGGER checkout_order_complete AFTER INSERT OR UPDATE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_order_complete()',t);
END LOOP; END; $$;
CREATE FUNCTION checkout_balance_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; BEGIN FOR target IN SELECT DISTINCT order_id FROM checkout_stock_allocations WHERE lot_id=NEW.lot_id LOOP PERFORM checkout_validate_order(target); END LOOP; RETURN NEW; END; $$;
CREATE CONSTRAINT TRIGGER checkout_balance_complete AFTER UPDATE ON inventory_balances DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_balance_complete();
-- Publication component identities are durable: changing content needs a new component UUID.
CREATE FUNCTION checkout_plan_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p checkout_plan_versions; target UUID;
BEGIN
 target=CASE WHEN TG_TABLE_NAME='checkout_plan_versions' THEN (to_jsonb(NEW)->>'id')::UUID ELSE (to_jsonb(NEW)->>'publication_id')::UUID END;
 SELECT * INTO STRICT p FROM checkout_plan_versions WHERE id=target;
 IF p.component_count<>(SELECT count(*) FROM checkout_plan_components WHERE publication_id=target) OR
    p.component_count<>jsonb_array_length(p.payload->'plans')+1 OR
    NOT EXISTS(SELECT 1 FROM checkout_plan_components c JOIN checkout_evidence_components e ON e.id=c.component_id
      WHERE c.publication_id=target AND e.kind='POLICY' AND e.payload=p.payload->'policy' AND e.id=(p.payload->'policy'->>'versionId')::UUID) OR
    EXISTS(SELECT 1 FROM jsonb_array_elements(p.payload->'plans') j WHERE NOT EXISTS(
      SELECT 1 FROM checkout_plan_components c JOIN checkout_evidence_components e ON e.id=c.component_id
      WHERE c.publication_id=target AND e.kind='PLAN' AND e.payload=j AND e.id=(j->>'versionId')::UUID)) THEN
  RAISE EXCEPTION 'Checkout plan component set incomplete' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER checkout_plan_complete AFTER INSERT ON checkout_plan_versions DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_plan_complete();
CREATE CONSTRAINT TRIGGER checkout_plan_complete AFTER INSERT ON checkout_plan_components DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_plan_complete();
-- V8 calendars observe the same current occupancy pointer. No alternative capacity counter exists.
CREATE FUNCTION checkout_validate_resource(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE base checkout_resource_bases; cur UUID; start_time TIMESTAMPTZ; end_time TIMESTAMPTZ; point TIMESTAMPTZ; expected BIGINT; actual BIGINT;
BEGIN
 SELECT * INTO base FROM checkout_resource_bases WHERE resource_id=target;
 IF NOT FOUND THEN RETURN; END IF;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=base.version_id AND resource_id=target AND scope_id=base.resource_scope) THEN
  RAISE EXCEPTION 'Checkout occupancy base binding mismatch' USING ERRCODE='23514'; END IF;
 SELECT version_id INTO STRICT cur FROM resource_occupancy_current WHERE resource_id=target AND scope_id=base.resource_scope;
 IF NOT EXISTS(SELECT 1 FROM checkout_occupancy_publications p JOIN checkout_effects e ON e.id=p.effect_id
   JOIN resource_occupancy_versions v ON v.id=p.version_id
   WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED')
   AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) THEN
  RAISE EXCEPTION 'Checkout occupancy provenance mismatch' USING ERRCODE='23514'; END IF;
 SELECT effective_from,effective_until INTO STRICT start_time,end_time FROM resource_occupancy_versions WHERE id=base.version_id;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=cur AND effective_from=start_time AND effective_until=end_time) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state='AWAITING_PAYMENT' AND (a.start_at<start_time OR a.end_at>end_time)) THEN
  RAISE EXCEPTION 'Checkout occupancy coverage mismatch' USING ERRCODE='23514'; END IF;
 FOR point IN
  SELECT start_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT end_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT a.start_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state='AWAITING_PAYMENT'
  UNION SELECT a.end_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state='AWAITING_PAYMENT'
 LOOP
  SELECT coalesce(sum(units),0) INTO expected FROM resource_occupancy_segments WHERE version_id=base.version_id AND start_at<=point AND end_at>point;
  SELECT expected+coalesce(sum(a.units),0) INTO expected FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state='AWAITING_PAYMENT' AND a.start_at<=point AND a.end_at>point;
  SELECT coalesce(sum(units),0) INTO actual FROM resource_occupancy_segments WHERE version_id=cur AND start_at<=point AND end_at>point;
  IF actual<>expected THEN RAISE EXCEPTION 'Checkout occupancy projection mismatch' USING ERRCODE='23514'; END IF;
 END LOOP;
 -- A qualification publication cannot silently remove a skill required by an unreleased booking.
 IF EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill
   WHERE a.resource_id=target AND o.state='AWAITING_PAYMENT' AND NOT EXISTS(
    SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID
     AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at)) THEN
  RAISE EXCEPTION 'Checkout required skill no longer covers booking' USING ERRCODE='23514'; END IF;
END; $$;
CREATE FUNCTION checkout_resource_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID;
BEGIN
 IF TG_TABLE_NAME='checkout_orders' THEN
  FOR target IN SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=NEW.id LOOP PERFORM checkout_validate_resource(target); END LOOP;
 ELSE PERFORM checkout_validate_resource(CASE WHEN TG_TABLE_NAME='resources' THEN (to_jsonb(NEW)->>'id')::UUID ELSE (to_jsonb(NEW)->>'resource_id')::UUID END); END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER checkout_resource_complete AFTER INSERT OR UPDATE ON resource_occupancy_current DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_resource_complete();
CREATE CONSTRAINT TRIGGER checkout_resource_complete AFTER UPDATE ON resources DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_resource_complete();
CREATE CONSTRAINT TRIGGER checkout_resource_complete AFTER INSERT ON checkout_resource_allocations DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_resource_complete();
CREATE CONSTRAINT TRIGGER checkout_resource_complete AFTER INSERT OR UPDATE ON checkout_orders DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_resource_complete();
CREATE FUNCTION checkout_scope_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE s checkout_scopes;
BEGIN
 SELECT * INTO STRICT s FROM checkout_scopes WHERE id=NEW.id;
 IF s.revision=0 THEN
  IF s.active_plan IS NOT NULL THEN RAISE EXCEPTION 'Initial checkout scope cannot publish' USING ERRCODE='23514'; END IF;
 ELSIF NOT EXISTS(SELECT 1 FROM checkout_effects e WHERE e.scope_id=s.id AND e.result_version=s.revision AND
  ((s.active_plan IS NULL AND e.kind='PLAN_REVOKED' AND e.target_id=s.id) OR
   (s.active_plan IS NOT NULL AND e.kind='PLAN_PUBLISHED' AND e.target_id=s.active_plan AND EXISTS(
     SELECT 1 FROM checkout_plan_versions p WHERE p.id=s.active_plan AND p.scope_id=s.id AND p.revision=s.revision AND p.effect_id=e.id)))) THEN
  RAISE EXCEPTION 'Checkout scope publication/revocation incomplete' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER checkout_scope_complete AFTER INSERT OR UPDATE ON checkout_scopes DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_scope_complete();
CREATE FUNCTION checkout_occupancy_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM checkout_resource_bases b JOIN checkout_effects e ON e.id=NEW.effect_id
  JOIN resource_occupancy_versions v ON v.id=NEW.version_id
  WHERE b.resource_id=NEW.resource_id AND v.resource_id=b.resource_id AND v.scope_id=b.resource_scope AND v.evidence_ref=e.id
   AND e.scope_id=b.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED') AND EXISTS(
    SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=e.target_id AND a.resource_id=b.resource_id AND a.scope_id=e.scope_id)) THEN
  RAISE EXCEPTION 'Checkout occupancy publication/effect binding mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER checkout_occupancy_complete AFTER INSERT ON checkout_occupancy_publications DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION checkout_occupancy_complete();

CREATE INDEX ix_checkout_lot_allocations ON checkout_stock_allocations(lot_id,order_id);
CREATE INDEX ix_checkout_resource_bookings ON checkout_resource_allocations(resource_id,start_at,end_at,order_id);
CREATE INDEX ix_checkout_actor_effects ON checkout_effects(scope_id,actor_ref,completed_at);
