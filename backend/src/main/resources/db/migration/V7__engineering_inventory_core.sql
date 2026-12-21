-- B2-E only: no stock, sources, accounts, grants, keys, operational configuration or activation seed.
-- Scope rows are the separately ranked B2 writer guard. All command writers fence Users first.
CREATE TABLE inventory_scopes (id UUID PRIMARY KEY);
CREATE TABLE inventory_locations (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
    UNIQUE(id,scope_id)
);
CREATE TABLE inventory_grants (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
    subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    capability VARCHAR(40) NOT NULL CHECK(capability IN ('B2_RECEIPT_DRAFT','B2_RECEIPT_READ','B2_RECEIPT_POST',
      'B2_QC_REVIEW','B2_SAFETY_FREEZE','B2_INCIDENT_RECORD','B2_CORRECTION_REQUEST','B2_CORRECTION_APPROVE','B2_AVAILABILITY_READ')),
    issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), approval_ref UUID NOT NULL,
    valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), CHECK(valid_until>created_at)
);
-- An attested source is not client authority. No live source/provisioning writer is supplied.
CREATE TABLE inventory_sources (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
    kind VARCHAR(24) NOT NULL CHECK(kind IN ('OPENING_STOCKTAKE','EXTERNAL_DELIVERY')),
    party_ref UUID NOT NULL, occurrence_ref UUID NOT NULL, evidence_ref UUID NOT NULL,
    received_at TIMESTAMPTZ NOT NULL CHECK(isfinite(received_at)), cutoff_at TIMESTAMPTZ,
    valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)),
    line_count SMALLINT NOT NULL DEFAULT 1 CHECK(line_count BETWEEN 1 AND 20),
    CHECK((kind='OPENING_STOCKTAKE' AND cutoff_at IS NOT NULL AND isfinite(cutoff_at) AND cutoff_at<=received_at)
       OR (kind='EXTERNAL_DELIVERY' AND cutoff_at IS NULL)),
    UNIQUE(id,scope_id), UNIQUE(scope_id,kind,party_ref,occurrence_ref)
);
CREATE TABLE inventory_source_documents (
    scope_id UUID NOT NULL, source_id UUID NOT NULL, document_ref UUID NOT NULL,
    PRIMARY KEY(scope_id,source_id,document_ref),
    FOREIGN KEY(source_id,scope_id) REFERENCES inventory_sources(id,scope_id) ON DELETE RESTRICT
);
CREATE TABLE inventory_source_lines (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL, source_id UUID NOT NULL,
    line_ref UUID NOT NULL, physical_line_ref UUID NOT NULL, location_id UUID NOT NULL,
    ingredient_id UUID REFERENCES ingredients(id) ON DELETE RESTRICT,
    variant_id UUID REFERENCES product_variants(id) ON DELETE RESTRICT,
    unit_id UUID NOT NULL REFERENCES measurement_units(id) ON DELETE RESTRICT,
    quantity NUMERIC NOT NULL CHECK(quantity>0 AND quantity<=999999999999999999.999999 AND scale(quantity)<=6),
    batch_ref UUID NOT NULL, evidence_ref UUID NOT NULL, expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at)),
    CHECK(num_nonnulls(ingredient_id,variant_id)=1),
    CHECK(variant_id IS NULL OR (quantity=trunc(quantity) AND quantity<=1000000000)),
    FOREIGN KEY(source_id,scope_id) REFERENCES inventory_sources(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(location_id,scope_id) REFERENCES inventory_locations(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(source_id,line_ref), UNIQUE(scope_id,physical_line_ref), UNIQUE(id,scope_id,location_id,unit_id)
);
CREATE TABLE inventory_receipts (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL, source_id UUID NOT NULL,
    maker_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
    state VARCHAR(8) NOT NULL CHECK(state IN ('DRAFT','POSTED','VOID')),
    posted_by UUID REFERENCES users(id) ON DELETE RESTRICT, posted_at TIMESTAMPTZ,
    FOREIGN KEY(source_id,scope_id) REFERENCES inventory_sources(id,scope_id) ON DELETE RESTRICT,
    CHECK((state='POSTED' AND posted_by IS NOT NULL AND posted_at IS NOT NULL AND isfinite(posted_at)) OR
      (state<>'POSTED' AND posted_by IS NULL AND posted_at IS NULL)),
    UNIQUE(id,scope_id), UNIQUE(id,scope_id,source_id)
);
CREATE TABLE inventory_posted_sources (
    source_id UUID NOT NULL, scope_id UUID NOT NULL, receipt_id UUID NOT NULL,
    PRIMARY KEY(source_id,scope_id), UNIQUE(receipt_id),
    FOREIGN KEY(receipt_id,scope_id,source_id) REFERENCES inventory_receipts(id,scope_id,source_id) ON DELETE RESTRICT
);
CREATE TABLE inventory_lots (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL, receipt_id UUID NOT NULL, source_line_id UUID NOT NULL,
    location_id UUID NOT NULL, unit_id UUID NOT NULL,
    posted_by UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(receipt_id,scope_id) REFERENCES inventory_receipts(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(source_line_id,scope_id,location_id,unit_id) REFERENCES inventory_source_lines(id,scope_id,location_id,unit_id) ON DELETE RESTRICT,
    UNIQUE(source_line_id), UNIQUE(id,scope_id), UNIQUE(id,scope_id,location_id,unit_id)
);
CREATE TABLE inventory_balances (
    lot_id UUID PRIMARY KEY, scope_id UUID NOT NULL, location_id UUID NOT NULL, unit_id UUID NOT NULL,
    on_hand NUMERIC NOT NULL CHECK(on_hand>=0 AND on_hand<=999999999999999999.999999 AND scale(on_hand)<=6),
    held NUMERIC NOT NULL DEFAULT 0 CHECK(held>=0 AND held<=999999999999999999.999999 AND scale(held)<=6),
    committed NUMERIC NOT NULL DEFAULT 0 CHECK(committed>=0 AND committed<=999999999999999999.999999 AND scale(committed)<=6),
    frozen BOOLEAN NOT NULL DEFAULT false, version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
    CHECK(held+committed<=on_hand),
    FOREIGN KEY(lot_id,scope_id,location_id,unit_id) REFERENCES inventory_lots(id,scope_id,location_id,unit_id) ON DELETE RESTRICT
);
CREATE TABLE inventory_effects (
    id UUID PRIMARY KEY, actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scope_id UUID NOT NULL REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
    kind VARCHAR(32) NOT NULL CHECK(kind IN ('RECEIPT_DRAFTED','RECEIPT_REVISED','RECEIPT_POSTED','RECEIPT_VOIDED','QC_REVIEWED','INCIDENT_RECORDED','SOURCE_CORRECTED')),
    receipt_id UUID, lot_id UUID, result_version BIGINT NOT NULL CHECK(result_version>=0),
    completed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(completed_at)),
    CHECK((kind LIKE 'RECEIPT_%' AND receipt_id IS NOT NULL AND lot_id IS NULL) OR
      (kind NOT LIKE 'RECEIPT_%' AND lot_id IS NOT NULL AND receipt_id IS NULL)),
    FOREIGN KEY(receipt_id,scope_id) REFERENCES inventory_receipts(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(lot_id,scope_id) REFERENCES inventory_lots(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,actor_id,scope_id,kind), UNIQUE(id,scope_id)
);
CREATE TABLE inventory_command_receipts (
    actor_id UUID NOT NULL, scope_id UUID NOT NULL, operation VARCHAR(32) NOT NULL,
    key_mac CHAR(128) NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),
    key_check_mac CHAR(128) NOT NULL CHECK(key_check_mac ~ '^[a-f0-9]{128}$'),
    request_mac CHAR(128) NOT NULL CHECK(request_mac ~ '^[a-f0-9]{128}$'),
    body_mac CHAR(128) NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),
    canonical_version SMALLINT NOT NULL CHECK(canonical_version=1), effect_id UUID NOT NULL UNIQUE,
    PRIMARY KEY(actor_id,scope_id,operation,key_mac),
    FOREIGN KEY(effect_id,actor_id,scope_id,operation) REFERENCES inventory_effects(id,actor_id,scope_id,kind) ON DELETE RESTRICT
);
CREATE INDEX ix_inventory_quota ON inventory_effects(actor_id,scope_id,completed_at);
CREATE TABLE inventory_correction_approvals (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id) ON DELETE RESTRICT,
    original_movement_id UUID NOT NULL, occurrence_ref UUID NOT NULL,
    requester_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    approver_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    approver_epoch BIGINT NOT NULL CHECK(approver_epoch>=0),
    quantity NUMERIC NOT NULL CHECK(quantity>0 AND quantity<=999999999999999999.999999 AND scale(quantity)<=6),
    evidence_ref UUID NOT NULL, valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)),
    CHECK(requester_id<>approver_id), UNIQUE(scope_id,occurrence_ref), UNIQUE(id,scope_id)
);
CREATE TABLE inventory_movements (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL, lot_id UUID NOT NULL, effect_id UUID NOT NULL,
    kind VARCHAR(8) NOT NULL CHECK(kind IN ('CREDIT','REVERSAL')),
    quantity NUMERIC NOT NULL CHECK(quantity<>0 AND abs(quantity)<=999999999999999999.999999 AND scale(quantity)<=6),
    original_id UUID, approval_id UUID UNIQUE,
    CHECK((kind='CREDIT' AND quantity>0 AND original_id IS NULL AND approval_id IS NULL) OR
      (kind='REVERSAL' AND quantity<0 AND original_id IS NOT NULL AND approval_id IS NOT NULL)),
    FOREIGN KEY(lot_id,scope_id) REFERENCES inventory_lots(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES inventory_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    FOREIGN KEY(approval_id,scope_id) REFERENCES inventory_correction_approvals(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,scope_id), UNIQUE(id,scope_id,lot_id),
    FOREIGN KEY(original_id,scope_id,lot_id) REFERENCES inventory_movements(id,scope_id,lot_id) ON DELETE RESTRICT
);
CREATE UNIQUE INDEX uq_inventory_credit ON inventory_movements(lot_id) WHERE kind='CREDIT';
ALTER TABLE inventory_correction_approvals ADD CONSTRAINT fk_inventory_approval_original
    FOREIGN KEY(original_movement_id,scope_id) REFERENCES inventory_movements(id,scope_id) ON DELETE RESTRICT;
CREATE TABLE inventory_qc_events (
    id UUID PRIMARY KEY, lot_id UUID NOT NULL, scope_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>=0),
    actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    outcome VARCHAR(16) NOT NULL CHECK(outcome IN ('PENDING','ACCEPTED','QUARANTINED','REJECTED')),
    evidence_ref UUID NOT NULL, valid_until TIMESTAMPTZ,
    effect_id UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK((outcome='ACCEPTED' AND valid_until IS NOT NULL AND isfinite(valid_until) AND valid_until>created_at)
      OR (outcome<>'ACCEPTED' AND valid_until IS NULL)),
    FOREIGN KEY(lot_id,scope_id) REFERENCES inventory_lots(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES inventory_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    UNIQUE(lot_id,version), UNIQUE(id,lot_id,scope_id,version)
);
CREATE TABLE inventory_qc (
    lot_id UUID PRIMARY KEY, scope_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>=0), event_id UUID NOT NULL,
    FOREIGN KEY(event_id,lot_id,scope_id,version) REFERENCES inventory_qc_events(id,lot_id,scope_id,version) ON DELETE RESTRICT
);
CREATE TABLE inventory_incidents (
    id UUID PRIMARY KEY, lot_id UUID NOT NULL, scope_id UUID NOT NULL, effect_id UUID NOT NULL,
    kind VARCHAR(16) NOT NULL CHECK(kind IN ('COUNT_SHORTAGE','QUALITY_LOSS','MISSING_GOODS')),
    observed_qty NUMERIC CHECK(observed_qty>=0 AND observed_qty<=999999999999999999.999999 AND scale(observed_qty)<=6),
    cutoff_at TIMESTAMPTZ NOT NULL CHECK(isfinite(cutoff_at)), evidence_ref UUID NOT NULL,
    CHECK(kind='QUALITY_LOSS' OR observed_qty IS NOT NULL),
    FOREIGN KEY(lot_id,scope_id) REFERENCES inventory_lots(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES inventory_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION inventory_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Inventory history is immutable' USING ERRCODE='23514'; END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['inventory_sources','inventory_source_documents','inventory_source_lines','inventory_locations',
      'inventory_posted_sources','inventory_lots','inventory_effects','inventory_command_receipts','inventory_correction_approvals',
      'inventory_movements','inventory_qc_events','inventory_incidents'] LOOP
        EXECUTE format('CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION inventory_immutable()',t);
        EXECUTE format('CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable()',t);
    END LOOP;
END; $$;
CREATE FUNCTION inventory_mutable_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Inventory root history retained' USING ERRCODE='23514'; END IF;
    IF NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Inventory version conflict' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='inventory_receipts' THEN
        IF OLD.state<>'DRAFT' OR (NEW.id,NEW.scope_id,NEW.maker_id) IS DISTINCT FROM (OLD.id,OLD.scope_id,OLD.maker_id) THEN
            RAISE EXCEPTION 'Receipt immutable after completion' USING ERRCODE='23514'; END IF;
    ELSIF TG_TABLE_NAME='inventory_balances' THEN
        IF (NEW.lot_id,NEW.scope_id,NEW.location_id,NEW.unit_id) IS DISTINCT FROM (OLD.lot_id,OLD.scope_id,OLD.location_id,OLD.unit_id) OR (OLD.frozen AND NOT NEW.frozen) THEN
            RAISE EXCEPTION 'Balance identity/freeze immutable' USING ERRCODE='23514'; END IF;
    ELSE
        IF (NEW.lot_id,NEW.scope_id) IS DISTINCT FROM (OLD.lot_id,OLD.scope_id) THEN RAISE EXCEPTION 'QC identity immutable' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['inventory_receipts','inventory_balances','inventory_qc'] LOOP
        EXECUTE format('CREATE TRIGGER inventory_root BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION inventory_mutable_root()',t);
        EXECUTE format('CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable()',t);
    END LOOP;
END; $$;
CREATE FUNCTION inventory_grant_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Grant history retained' USING ERRCODE='23514'; END IF;
    IF OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR (to_jsonb(OLD)-'revoked_at') IS DISTINCT FROM (to_jsonb(NEW)-'revoked_at') THEN
        RAISE EXCEPTION 'Only grant revocation allowed' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER inventory_grant_revoke BEFORE UPDATE OR DELETE ON inventory_grants FOR EACH ROW EXECUTE FUNCTION inventory_grant_revoke_only();
CREATE TRIGGER inventory_grant_no_truncate BEFORE TRUNCATE ON inventory_grants FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
-- Immutable declared count closes the source aggregate before a command may reference it.
-- Registry ingestion is test-fixture-only; no live provisioner is present in B2-E.
CREATE FUNCTION inventory_source_line_bound() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE maximum INTEGER;
BEGIN
    SELECT line_count INTO STRICT maximum FROM inventory_sources WHERE id=NEW.source_id AND scope_id=NEW.scope_id FOR UPDATE;
    IF (SELECT count(*) FROM inventory_source_lines WHERE source_id=NEW.source_id)>=maximum OR
       EXISTS(SELECT 1 FROM inventory_receipts WHERE source_id=NEW.source_id) THEN
        RAISE EXCEPTION 'Attested source line set closed' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER inventory_source_line_bound BEFORE INSERT ON inventory_source_lines FOR EACH ROW EXECUTE FUNCTION inventory_source_line_bound();
CREATE FUNCTION inventory_validate_lot() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; l inventory_lots; b inventory_balances; s inventory_source_lines; r inventory_receipts;
BEGIN
    IF TG_TABLE_NAME='inventory_lots' THEN target=NEW.id; ELSE target=NEW.lot_id; END IF;
    SELECT * INTO STRICT l FROM inventory_lots WHERE id=target;
    SELECT * INTO STRICT b FROM inventory_balances WHERE lot_id=target;
    SELECT * INTO STRICT s FROM inventory_source_lines WHERE id=l.source_line_id;
    SELECT * INTO STRICT r FROM inventory_receipts WHERE id=l.receipt_id;
    IF s.variant_id IS NOT NULL AND (b.on_hand<>trunc(b.on_hand) OR b.held<>trunc(b.held) OR b.committed<>trunc(b.committed)
      OR EXISTS(SELECT 1 FROM inventory_movements WHERE lot_id=target AND quantity<>trunc(quantity))) THEN
        RAISE EXCEPTION 'Finished stock quantities must be integral' USING ERRCODE='23514'; END IF;
    IF r.state<>'POSTED' OR r.source_id<>s.source_id OR NOT EXISTS(SELECT 1 FROM inventory_qc WHERE lot_id=target)
      OR b.on_hand<>(SELECT coalesce(sum(quantity),0) FROM inventory_movements WHERE lot_id=target)
      OR (SELECT count(*) FROM inventory_movements WHERE lot_id=target AND kind='CREDIT' AND quantity=s.quantity)<>1 THEN
        RAISE EXCEPTION 'Inventory ledger projection mismatch' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['inventory_lots','inventory_balances','inventory_movements','inventory_qc'] LOOP
        EXECUTE format('CREATE CONSTRAINT TRIGGER inventory_ledger_complete AFTER INSERT OR UPDATE ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_validate_lot()',t);
    END LOOP;
END; $$;
CREATE FUNCTION inventory_validate_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state='POSTED' THEN
        IF NOT EXISTS(SELECT 1 FROM inventory_posted_sources WHERE receipt_id=NEW.id AND source_id=NEW.source_id) OR
          (SELECT count(*) FROM inventory_lots WHERE receipt_id=NEW.id)<>(SELECT count(*) FROM inventory_source_lines WHERE source_id=NEW.source_id) OR
          NOT EXISTS(SELECT 1 FROM inventory_lots WHERE receipt_id=NEW.id) THEN
            RAISE EXCEPTION 'Posted receipt incomplete' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER inventory_receipt_complete AFTER INSERT OR UPDATE ON inventory_receipts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_validate_receipt();
CREATE FUNCTION inventory_validate_movement() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE a inventory_correction_approvals; orig inventory_movements; maker UUID;
BEGIN
    IF NEW.kind='REVERSAL' THEN
        SELECT * INTO STRICT a FROM inventory_correction_approvals WHERE id=NEW.approval_id;
        SELECT * INTO STRICT orig FROM inventory_movements WHERE id=NEW.original_id;
        SELECT posted_by INTO maker FROM inventory_lots WHERE id=NEW.lot_id;
        IF orig.kind<>'CREDIT' OR a.original_movement_id<>orig.id OR a.quantity<>-NEW.quantity OR a.approver_id=maker OR
          (SELECT coalesce(-sum(quantity),0) FROM inventory_movements WHERE original_id=orig.id)>orig.quantity THEN
            RAISE EXCEPTION 'Invalid bounded reversal' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER inventory_movement_valid AFTER INSERT ON inventory_movements
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_validate_movement();
CREATE FUNCTION inventory_validate_qc() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE l inventory_lots; r inventory_receipts; expiry TIMESTAMPTZ; previous TEXT;
BEGIN
    SELECT * INTO STRICT l FROM inventory_lots WHERE id=NEW.lot_id;
    SELECT * INTO STRICT r FROM inventory_receipts WHERE id=l.receipt_id;
    SELECT expires_at INTO expiry FROM inventory_source_lines WHERE id=l.source_line_id;
    IF NEW.version=0 THEN
        IF NEW.outcome<>'PENDING' OR NEW.actor_id<>l.posted_by THEN RAISE EXCEPTION 'Initial QC must be pending' USING ERRCODE='23514'; END IF;
    ELSE
        SELECT outcome INTO previous FROM inventory_qc_events WHERE lot_id=NEW.lot_id AND version=NEW.version-1;
        IF previous IS NULL OR previous='REJECTED' OR NEW.outcome='PENDING' OR NEW.outcome=previous OR NEW.actor_id IN (l.posted_by,r.maker_id) THEN
            RAISE EXCEPTION 'Invalid QC transition or reviewer' USING ERRCODE='23514'; END IF;
    END IF;
    IF NEW.outcome='ACCEPTED' AND NEW.valid_until>expiry THEN RAISE EXCEPTION 'QC exceeds expiry' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER inventory_qc_valid BEFORE INSERT ON inventory_qc_events FOR EACH ROW EXECUTE FUNCTION inventory_validate_qc();
CREATE FUNCTION inventory_validate_incident_quantity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.observed_qty IS NOT NULL AND EXISTS(SELECT 1 FROM inventory_lots l JOIN inventory_source_lines s ON s.id=l.source_line_id
      WHERE l.id=NEW.lot_id AND s.variant_id IS NOT NULL) AND
      (NEW.observed_qty<>trunc(NEW.observed_qty) OR NEW.observed_qty>1000000000) THEN
        RAISE EXCEPTION 'Finished stock quantities must be integral' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER inventory_incident_quantity BEFORE INSERT ON inventory_incidents FOR EACH ROW EXECUTE FUNCTION inventory_validate_incident_quantity();
CREATE FUNCTION inventory_complete_effect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; e inventory_effects;
BEGIN
    IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
    ELSIF TG_TABLE_NAME='inventory_effects' THEN target=NEW.id;
    ELSE target=NEW.effect_id; END IF;
    SELECT * INTO STRICT e FROM inventory_effects WHERE id=target;
    IF (SELECT count(*) FROM inventory_command_receipts WHERE effect_id=target)<>1 OR
       (SELECT count(*) FROM audit_events WHERE resource_type='B2_COMMAND_EFFECT' AND resource_ref=target::TEXT)<>1 OR
       NOT EXISTS(SELECT 1 FROM audit_events WHERE resource_type='B2_COMMAND_EFFECT' AND resource_ref=target::TEXT
          AND action='B2_'||e.kind AND outcome='SUCCESS' AND actor_ref=e.actor_id::TEXT) THEN
        RAISE EXCEPTION 'Inventory effect requires one typed receipt and SUCCESS audit' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER inventory_effect_complete AFTER INSERT ON inventory_effects
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_complete_effect();
CREATE CONSTRAINT TRIGGER inventory_command_complete AFTER INSERT ON inventory_command_receipts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_complete_effect();
CREATE CONSTRAINT TRIGGER inventory_audit_complete AFTER INSERT ON audit_events
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.resource_type='B2_COMMAND_EFFECT') EXECUTE FUNCTION inventory_complete_effect();
