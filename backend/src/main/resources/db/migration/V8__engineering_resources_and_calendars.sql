-- B2-E only. No scopes, assets, staff, grants, calendars, skills, keys or operational seed.
-- Own guard/effect namespace preserves every applied V1-V7 contract and Inventory audit validator.
CREATE TABLE resource_scopes (id UUID PRIMARY KEY);
CREATE TABLE resource_grants (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES resource_scopes(id) ON DELETE RESTRICT,
    subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    capability VARCHAR(40) NOT NULL CHECK(capability IN ('B2_RESOURCE_MANAGE','B2_EMPLOYEE_LINK',
      'B2_QUALIFICATION_PUBLISH','B2_CALENDAR_PUBLISH','B2_AVAILABILITY_READ','B2_SAFETY_FREEZE')),
    issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), approval_ref UUID NOT NULL,
    valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), CHECK(valid_until>created_at)
);
CREATE TABLE resources (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES resource_scopes(id) ON DELETE RESTRICT,
    physical_ref UUID NOT NULL, kind VARCHAR(12) NOT NULL CHECK(kind IN ('STAFF','STATION','MACHINE','COOLING','STORAGE','PACKING','HANDOFF')),
    unit_code VARCHAR(24) NOT NULL CHECK(unit_code ~ '^[A-Z][A-Z0-9_]{0,23}$'),
    units SMALLINT NOT NULL CHECK(units BETWEEN 1 AND 1000), evidence_ref UUID NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0), frozen BOOLEAN NOT NULL DEFAULT false,
    qualification_version_id UUID, CHECK(kind<>'STAFF' OR units=1),
    UNIQUE(scope_id,physical_ref), UNIQUE(id,scope_id)
);
CREATE TABLE resource_calendars (
    id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES resource_scopes(id) ON DELETE RESTRICT,
    resource_id UUID, kind VARCHAR(16) NOT NULL CHECK(kind IN ('SERVICE','PRODUCTION','STAFF_SHIFT','EQUIPMENT','STORAGE')),
    version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0), active_version_id UUID,
    CHECK((kind IN ('SERVICE','PRODUCTION') AND resource_id IS NULL) OR
      (kind NOT IN ('SERVICE','PRODUCTION') AND resource_id IS NOT NULL)),
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,scope_id), UNIQUE NULLS NOT DISTINCT(scope_id,kind,resource_id)
);
CREATE TABLE resource_effects (
    id UUID PRIMARY KEY, actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scope_id UUID NOT NULL REFERENCES resource_scopes(id) ON DELETE RESTRICT,
    kind VARCHAR(32) NOT NULL CHECK(kind IN ('RESOURCE_REGISTERED','EMPLOYEE_LINKED','EMPLOYEE_UNLINKED',
      'QUALIFICATIONS_PUBLISHED','CALENDAR_PUBLISHED','RESOURCE_FROZEN')),
    resource_id UUID, calendar_id UUID, result_version BIGINT NOT NULL CHECK(result_version>=0),
    completed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(completed_at)),
    CHECK((kind='CALENDAR_PUBLISHED' AND calendar_id IS NOT NULL AND resource_id IS NULL) OR
      (kind<>'CALENDAR_PUBLISHED' AND resource_id IS NOT NULL AND calendar_id IS NULL)),
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(calendar_id,scope_id) REFERENCES resource_calendars(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,actor_id,scope_id,kind), UNIQUE(id,scope_id)
);
CREATE UNIQUE INDEX uq_resource_registration ON resource_effects(resource_id) WHERE kind='RESOURCE_REGISTERED';
CREATE INDEX ix_resource_quota ON resource_effects(actor_id,scope_id,completed_at);
CREATE TABLE resource_command_receipts (
    actor_id UUID NOT NULL, scope_id UUID NOT NULL, operation VARCHAR(32) NOT NULL,
    key_mac CHAR(128) NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'),
    key_check_mac CHAR(128) NOT NULL CHECK(key_check_mac ~ '^[a-f0-9]{128}$'),
    request_mac CHAR(128) NOT NULL CHECK(request_mac ~ '^[a-f0-9]{128}$'),
    body_mac CHAR(128) NOT NULL CHECK(body_mac ~ '^[a-f0-9]{128}$'),
    canonical_version SMALLINT NOT NULL CHECK(canonical_version=1), effect_id UUID NOT NULL UNIQUE,
    PRIMARY KEY(actor_id,scope_id,operation,key_mac),
    FOREIGN KEY(effect_id,actor_id,scope_id,operation) REFERENCES resource_effects(id,actor_id,scope_id,kind) ON DELETE RESTRICT
);
CREATE TABLE resource_link_events (
    id UUID PRIMARY KEY, resource_id UUID NOT NULL, scope_id UUID NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
    state VARCHAR(8) NOT NULL CHECK(state IN ('ACTIVE','REVOKED')),
    evidence_ref UUID NOT NULL, version BIGINT NOT NULL CHECK(version>0), effect_id UUID NOT NULL UNIQUE,
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES resource_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    UNIQUE(id,resource_id,scope_id,user_id,issued_epoch,state)
);
CREATE TABLE resource_account_links (
    scope_id UUID NOT NULL, user_id UUID NOT NULL, resource_id UUID NOT NULL,
    issued_epoch BIGINT NOT NULL, state VARCHAR(8) NOT NULL, event_id UUID NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0), PRIMARY KEY(scope_id,user_id),
    FOREIGN KEY(event_id,resource_id,scope_id,user_id,issued_epoch,state)
      REFERENCES resource_link_events(id,resource_id,scope_id,user_id,issued_epoch,state) ON DELETE RESTRICT
);
CREATE INDEX ix_resource_current_links ON resource_account_links(resource_id) WHERE state='ACTIVE';
CREATE TABLE resource_qualification_versions (
    id UUID PRIMARY KEY, resource_id UUID NOT NULL, scope_id UUID NOT NULL,
    version BIGINT NOT NULL CHECK(version>0), entry_count SMALLINT NOT NULL CHECK(entry_count BETWEEN 0 AND 20),
    publisher_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT, effect_id UUID NOT NULL UNIQUE,
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES resource_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    UNIQUE(id,resource_id,scope_id), UNIQUE(resource_id,version)
);
CREATE TABLE resource_qualification_entries (
    version_id UUID NOT NULL, resource_id UUID NOT NULL, scope_id UUID NOT NULL, skill_ref UUID NOT NULL,
    level SMALLINT NOT NULL CHECK(level BETWEEN 1 AND 100), evidence_ref UUID NOT NULL,
    valid_from TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_from)),
    valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until) AND valid_until>valid_from),
    PRIMARY KEY(version_id,skill_ref),
    FOREIGN KEY(version_id,resource_id,scope_id) REFERENCES resource_qualification_versions(id,resource_id,scope_id) ON DELETE RESTRICT
);
ALTER TABLE resources ADD CONSTRAINT fk_resource_current_qualification
    FOREIGN KEY(qualification_version_id,id,scope_id) REFERENCES resource_qualification_versions(id,resource_id,scope_id)
    ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE resource_calendar_versions (
    id UUID PRIMARY KEY, calendar_id UUID NOT NULL, scope_id UUID NOT NULL,
    version BIGINT NOT NULL CHECK(version>0), publisher_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    timezone VARCHAR(32) NOT NULL CHECK(timezone='Asia/Ho_Chi_Minh'),
    coverage_from TIMESTAMPTZ NOT NULL CHECK(isfinite(coverage_from)),
    coverage_until TIMESTAMPTZ NOT NULL CHECK(isfinite(coverage_until) AND coverage_until>coverage_from AND coverage_until<=coverage_from+interval '31 days'),
    effective_from TIMESTAMPTZ NOT NULL CHECK(isfinite(effective_from)),
    effective_until TIMESTAMPTZ NOT NULL CHECK(isfinite(effective_until) AND effective_until>effective_from AND effective_until<=effective_from+interval '31 days'),
    raw_count SMALLINT NOT NULL CHECK(raw_count BETWEEN 0 AND 100),
    resolved_count SMALLINT NOT NULL CHECK(resolved_count BETWEEN 0 AND 100),
    base_version_id UUID, effect_id UUID NOT NULL UNIQUE,
    CHECK(coverage_from>=effective_from AND coverage_until<=effective_until),
    FOREIGN KEY(calendar_id,scope_id) REFERENCES resource_calendars(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(base_version_id,calendar_id,scope_id) REFERENCES resource_calendar_versions(id,calendar_id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES resource_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    UNIQUE(id,calendar_id,scope_id), UNIQUE(calendar_id,version)
);
ALTER TABLE resource_calendars ADD CONSTRAINT fk_resource_current_calendar
    FOREIGN KEY(active_version_id,id,scope_id) REFERENCES resource_calendar_versions(id,calendar_id,scope_id)
    ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE resource_calendar_segments (
    version_id UUID NOT NULL REFERENCES resource_calendar_versions(id) ON DELETE RESTRICT,
    number SMALLINT NOT NULL CHECK(number BETWEEN 1 AND 100),
    start_at TIMESTAMPTZ NOT NULL CHECK(isfinite(start_at)), end_at TIMESTAMPTZ NOT NULL CHECK(isfinite(end_at) AND end_at>start_at),
    units SMALLINT NOT NULL CHECK(units BETWEEN 0 AND 1000),
    kind VARCHAR(8) NOT NULL CHECK(kind IN ('OPEN','CLOSED','BREAK','LEAVE')), evidence_ref UUID NOT NULL,
    CHECK((kind='OPEN' AND units>0) OR (kind<>'OPEN' AND units=0)), PRIMARY KEY(version_id,number)
);
CREATE TABLE resource_calendar_resolved (LIKE resource_calendar_segments INCLUDING ALL);
ALTER TABLE resource_calendar_resolved ADD CONSTRAINT fk_resource_resolved_version
    FOREIGN KEY(version_id) REFERENCES resource_calendar_versions(id) ON DELETE RESTRICT;
CREATE TABLE resource_incidents (
    id UUID PRIMARY KEY, resource_id UUID NOT NULL, scope_id UUID NOT NULL,
    kind VARCHAR(24) NOT NULL CHECK(kind='SAFETY_FREEZE'), evidence_ref UUID NOT NULL,
    version BIGINT NOT NULL CHECK(version>0), effect_id UUID NOT NULL UNIQUE,
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(effect_id,scope_id) REFERENCES resource_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
-- Trusted disposable occupancy attestations only; no production allocation/admission writer exists.
-- Empty, covered certification is explicit zero. Missing certification is unknown, never zero.
CREATE TABLE resource_occupancy_versions (
    id UUID PRIMARY KEY, resource_id UUID NOT NULL, scope_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>0),
    effective_from TIMESTAMPTZ NOT NULL CHECK(isfinite(effective_from)),
    effective_until TIMESTAMPTZ NOT NULL CHECK(isfinite(effective_until) AND effective_until>effective_from AND effective_until<=effective_from+interval '31 days'),
    entry_count SMALLINT NOT NULL CHECK(entry_count BETWEEN 0 AND 100), evidence_ref UUID NOT NULL,
    FOREIGN KEY(resource_id,scope_id) REFERENCES resources(id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,resource_id,scope_id,version), UNIQUE(resource_id,version)
);
CREATE TABLE resource_occupancy_segments (
    version_id UUID NOT NULL REFERENCES resource_occupancy_versions(id) ON DELETE RESTRICT,
    number SMALLINT NOT NULL CHECK(number BETWEEN 1 AND 100),
    start_at TIMESTAMPTZ NOT NULL CHECK(isfinite(start_at)), end_at TIMESTAMPTZ NOT NULL CHECK(isfinite(end_at) AND end_at>start_at),
    units SMALLINT NOT NULL CHECK(units BETWEEN 1 AND 1000), PRIMARY KEY(version_id,number)
);
CREATE TABLE resource_occupancy_current (
    resource_id UUID PRIMARY KEY, scope_id UUID NOT NULL, version_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>0),
    FOREIGN KEY(version_id,resource_id,scope_id,version) REFERENCES resource_occupancy_versions(id,resource_id,scope_id,version) ON DELETE RESTRICT
);
CREATE FUNCTION resource_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Resource history is immutable' USING ERRCODE='23514'; END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['resource_effects','resource_command_receipts','resource_link_events',
      'resource_qualification_versions','resource_qualification_entries','resource_calendar_versions','resource_calendar_segments',
      'resource_calendar_resolved','resource_incidents','resource_occupancy_versions','resource_occupancy_segments'] LOOP
        EXECUTE format('CREATE TRIGGER resource_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION resource_immutable()',t);
        EXECUTE format('CREATE TRIGGER resource_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION resource_immutable()',t);
    END LOOP;
END; $$;
CREATE FUNCTION resource_root_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Resource root history retained' USING ERRCODE='23514'; END IF;
    IF NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Resource version conflict' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='resources' THEN
        IF (to_jsonb(NEW)-ARRAY['version','frozen','qualification_version_id']) IS DISTINCT FROM
           (to_jsonb(OLD)-ARRAY['version','frozen','qualification_version_id']) OR (OLD.frozen AND NOT NEW.frozen) THEN
            RAISE EXCEPTION 'Resource identity or freeze immutable' USING ERRCODE='23514'; END IF;
    ELSIF TG_TABLE_NAME='resource_calendars' THEN
        IF (to_jsonb(NEW)-ARRAY['version','active_version_id']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['version','active_version_id']) THEN
            RAISE EXCEPTION 'Calendar identity immutable' USING ERRCODE='23514'; END IF;
    ELSIF TG_TABLE_NAME='resource_account_links' THEN
        IF (NEW.scope_id,NEW.user_id) IS DISTINCT FROM (OLD.scope_id,OLD.user_id) OR (OLD.state='ACTIVE' AND NEW.resource_id<>OLD.resource_id) THEN
            RAISE EXCEPTION 'Explicit unlink required before reassignment' USING ERRCODE='23514'; END IF;
    ELSE
        IF (NEW.resource_id,NEW.scope_id) IS DISTINCT FROM (OLD.resource_id,OLD.scope_id) THEN
            RAISE EXCEPTION 'Occupancy identity immutable' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['resources','resource_calendars','resource_account_links','resource_occupancy_current'] LOOP
        EXECUTE format('CREATE TRIGGER resource_root BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION resource_root_update()',t);
        EXECUTE format('CREATE TRIGGER resource_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION resource_immutable()',t);
    END LOOP;
END; $$;
CREATE FUNCTION resource_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Resource grant history retained' USING ERRCODE='23514'; END IF;
    IF OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR (to_jsonb(OLD)-'revoked_at') IS DISTINCT FROM (to_jsonb(NEW)-'revoked_at') THEN
        RAISE EXCEPTION 'Only resource grant revocation allowed' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER resource_grant_revoke BEFORE UPDATE OR DELETE ON resource_grants FOR EACH ROW EXECUTE FUNCTION resource_revoke_only();
CREATE TRIGGER resource_grant_no_truncate BEFORE TRUNCATE ON resource_grants FOR EACH STATEMENT EXECUTE FUNCTION resource_immutable();
CREATE FUNCTION resource_entry_bound() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE maximum INTEGER; published BOOLEAN;
BEGIN
    IF TG_TABLE_NAME='resource_qualification_entries' THEN
        SELECT entry_count INTO STRICT maximum FROM resource_qualification_versions WHERE id=NEW.version_id FOR UPDATE;
        SELECT EXISTS(SELECT 1 FROM resources WHERE qualification_version_id=NEW.version_id) INTO published;
    ELSIF TG_TABLE_NAME='resource_occupancy_segments' THEN
        SELECT entry_count INTO STRICT maximum FROM resource_occupancy_versions WHERE id=NEW.version_id FOR UPDATE;
        SELECT EXISTS(SELECT 1 FROM resource_occupancy_current WHERE version_id=NEW.version_id) INTO published;
    ELSE
        IF TG_TABLE_NAME='resource_calendar_segments' THEN
            SELECT raw_count INTO STRICT maximum FROM resource_calendar_versions WHERE id=NEW.version_id FOR UPDATE;
        ELSE SELECT resolved_count INTO STRICT maximum FROM resource_calendar_versions WHERE id=NEW.version_id FOR UPDATE; END IF;
        SELECT EXISTS(SELECT 1 FROM resource_calendars WHERE active_version_id=NEW.version_id) INTO published;
    END IF;
    IF published THEN RAISE EXCEPTION 'Published resource set is closed' USING ERRCODE='23514'; END IF;
    EXECUTE format('SELECT count(*) >= $1 FROM %I WHERE version_id=$2',TG_TABLE_NAME) INTO published USING maximum,NEW.version_id;
    IF published THEN RAISE EXCEPTION 'Resource entry bound exceeded' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['resource_qualification_entries','resource_calendar_segments','resource_calendar_resolved','resource_occupancy_segments'] LOOP
        EXECUTE format('CREATE TRIGGER resource_entry_bound BEFORE INSERT ON %I FOR EACH ROW EXECUTE FUNCTION resource_entry_bound()',t);
    END LOOP;
END; $$;
CREATE FUNCTION resource_validate_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='resources' THEN
        IF NOT EXISTS(SELECT 1 FROM resource_effects WHERE resource_id=NEW.id AND scope_id=NEW.scope_id AND result_version=NEW.version) THEN
            RAISE EXCEPTION 'Resource transition requires effect' USING ERRCODE='23514'; END IF;
    ELSE
        IF NOT EXISTS(SELECT 1 FROM resource_calendars c JOIN resource_calendar_versions v ON v.id=c.active_version_id AND v.calendar_id=c.id AND v.version=c.version WHERE c.id=NEW.id) THEN
            RAISE EXCEPTION 'Calendar publication pointer incomplete' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER resource_complete_root AFTER INSERT OR UPDATE ON resources
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION resource_validate_root();
CREATE CONSTRAINT TRIGGER resource_complete_calendar AFTER INSERT OR UPDATE ON resource_calendars
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION resource_validate_root();
CREATE FUNCTION resource_validate_set() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c resource_calendars; cap INTEGER; amount INTEGER; rkind TEXT;
BEGIN
    IF TG_TABLE_NAME='resource_qualification_versions' THEN
        IF NEW.entry_count<>(SELECT count(*) FROM resource_qualification_entries WHERE version_id=NEW.id)
          OR NOT EXISTS(SELECT 1 FROM resources WHERE id=NEW.resource_id AND kind='STAFF') THEN
            RAISE EXCEPTION 'Qualification set incomplete or non-staff' USING ERRCODE='23514'; END IF;
    ELSIF TG_TABLE_NAME='resource_occupancy_versions' THEN
        SELECT units INTO STRICT cap FROM resources WHERE id=NEW.resource_id;
        IF NEW.entry_count<>(SELECT count(*) FROM resource_occupancy_segments WHERE version_id=NEW.id) OR
          EXISTS(SELECT 1 FROM resource_occupancy_segments WHERE version_id=NEW.id AND
            (start_at<NEW.effective_from OR end_at>NEW.effective_until OR units>cap)) OR
          EXISTS(SELECT 1 FROM resource_occupancy_segments a JOIN resource_occupancy_segments b ON a.version_id=b.version_id AND a.number<b.number
            WHERE a.version_id=NEW.id AND a.start_at<b.end_at AND b.start_at<a.end_at) THEN
            RAISE EXCEPTION 'Occupancy certification incomplete or contradictory' USING ERRCODE='23514'; END IF;
    ELSE
        SELECT * INTO STRICT c FROM resource_calendars WHERE id=NEW.calendar_id;
        IF c.resource_id IS NULL THEN cap=1; ELSE SELECT units,kind INTO STRICT cap,rkind FROM resources WHERE id=c.resource_id; END IF;
        IF c.resource_id IS NOT NULL AND NOT ((rkind='STAFF' AND c.kind='STAFF_SHIFT') OR
          (rkind='STORAGE' AND c.kind='STORAGE') OR (rkind NOT IN ('STAFF','STORAGE') AND c.kind='EQUIPMENT')) THEN
            RAISE EXCEPTION 'Calendar does not match resource kind' USING ERRCODE='23514'; END IF;
        IF NEW.raw_count<>(SELECT count(*) FROM resource_calendar_segments WHERE version_id=NEW.id) OR
          NEW.resolved_count<>(SELECT count(*) FROM resource_calendar_resolved WHERE version_id=NEW.id) OR
          EXISTS(SELECT 1 FROM resource_calendar_segments WHERE version_id=NEW.id AND (start_at<NEW.coverage_from OR end_at>NEW.coverage_until OR units>cap)) OR
          EXISTS(SELECT 1 FROM resource_calendar_resolved WHERE version_id=NEW.id AND (start_at<NEW.effective_from OR end_at>NEW.effective_until OR units>cap)) OR
          EXISTS(SELECT 1 FROM resource_calendar_segments a JOIN resource_calendar_segments b ON a.version_id=b.version_id AND a.number<b.number
            WHERE a.version_id=NEW.id AND a.kind='OPEN' AND b.kind='OPEN' AND a.units<>b.units AND a.start_at<b.end_at AND b.start_at<a.end_at) OR
          EXISTS(SELECT 1 FROM resource_calendar_resolved a JOIN resource_calendar_resolved b ON a.version_id=b.version_id AND a.number<b.number
            WHERE a.version_id=NEW.id AND a.start_at<b.end_at AND b.start_at<a.end_at) THEN
            RAISE EXCEPTION 'Calendar set incomplete or contradictory' USING ERRCODE='23514'; END IF;
        IF c.kind='SERVICE' AND EXISTS(SELECT 1 FROM resource_calendar_segments WHERE version_id=NEW.id AND kind='OPEN' AND
          ((start_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date<>(end_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
            OR (start_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time<time '08:00'
            OR (end_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time>time '20:00')) THEN
            RAISE EXCEPTION 'Service opening outside approved local bound' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['resource_qualification_versions','resource_calendar_versions','resource_occupancy_versions'] LOOP
        EXECUTE format('CREATE CONSTRAINT TRIGGER resource_set_complete AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION resource_validate_set()',t);
    END LOOP;
END; $$;
CREATE FUNCTION resource_complete_effect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; e resource_effects; valid BOOLEAN;
BEGIN
    IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
    ELSIF TG_TABLE_NAME='resource_effects' THEN target=NEW.id;
    ELSE target=NEW.effect_id; END IF;
    SELECT * INTO STRICT e FROM resource_effects WHERE id=target;
    IF e.kind IN ('EMPLOYEE_LINKED','EMPLOYEE_UNLINKED') THEN
        SELECT EXISTS(SELECT 1 FROM resource_link_events WHERE effect_id=e.id AND resource_id=e.resource_id AND version=e.result_version
          AND state=CASE WHEN e.kind='EMPLOYEE_LINKED' THEN 'ACTIVE' ELSE 'REVOKED' END) INTO valid;
    ELSIF e.kind='QUALIFICATIONS_PUBLISHED' THEN
        SELECT EXISTS(SELECT 1 FROM resource_qualification_versions WHERE effect_id=e.id AND resource_id=e.resource_id AND version=e.result_version) INTO valid;
    ELSIF e.kind='CALENDAR_PUBLISHED' THEN
        SELECT EXISTS(SELECT 1 FROM resource_calendar_versions WHERE effect_id=e.id AND calendar_id=e.calendar_id AND version=e.result_version) INTO valid;
    ELSIF e.kind='RESOURCE_FROZEN' THEN
        SELECT EXISTS(SELECT 1 FROM resource_incidents i JOIN resources r ON r.id=i.resource_id WHERE i.effect_id=e.id
          AND i.resource_id=e.resource_id AND i.version=e.result_version AND r.frozen) INTO valid;
    ELSE valid=(e.result_version=0); END IF;
    IF NOT valid OR (SELECT count(*) FROM resource_command_receipts WHERE effect_id=target)<>1 OR
       (SELECT count(*) FROM audit_events WHERE resource_type='B2_RESOURCE_EFFECT' AND resource_ref=target::TEXT)<>1 OR
       NOT EXISTS(SELECT 1 FROM audit_events WHERE resource_type='B2_RESOURCE_EFFECT' AND resource_ref=target::TEXT
          AND action='B2_'||e.kind AND outcome='SUCCESS' AND actor_ref=e.actor_id::TEXT) THEN
        RAISE EXCEPTION 'Resource effect requires typed fact receipt and one SUCCESS audit' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER resource_effect_complete AFTER INSERT ON resource_effects
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION resource_complete_effect();
CREATE CONSTRAINT TRIGGER resource_receipt_complete AFTER INSERT ON resource_command_receipts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION resource_complete_effect();
CREATE CONSTRAINT TRIGGER resource_audit_complete AFTER INSERT ON audit_events
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.resource_type='B2_RESOURCE_EFFECT') EXECUTE FUNCTION resource_complete_effect();
