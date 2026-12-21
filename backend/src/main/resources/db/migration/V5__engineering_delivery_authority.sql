-- Engineering-only authority core. No location, account, grant, policy or activation seed.
CREATE TABLE delivery_authority_guard (
    singleton BOOLEAN PRIMARY KEY CHECK (singleton)
);
INSERT INTO delivery_authority_guard VALUES (true);
CREATE TABLE delivery_authority_scopes (
    id UUID PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    active_publication_id UUID
);
CREATE TABLE delivery_authority_grants (
    id UUID PRIMARY KEY,
    subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scope_id UUID NOT NULL REFERENCES delivery_authority_scopes(id) ON DELETE RESTRICT,
    capability VARCHAR(64) NOT NULL CHECK (capability IN ('SHOP_LOCATION_SUBMIT','SHOP_LOCATION_REVIEW',
      'DELIVERY_POLICY_PUBLISH','DELIVERY_POLICY_REVOKE','DESTINATION_LOCATION_REVIEW',
      'DELIVERY_EVIDENCE_READ','DELIVERY_AUTHORITY_GRANT','DELIVERY_PRIVACY_REDACT')),
    required_role VARCHAR(40) NOT NULL REFERENCES roles(code) ON DELETE RESTRICT,
    approver_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    checker_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    approval_ref UUID NOT NULL,
    valid_until TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (approver_id <> subject_id AND checker_id <> subject_id AND approver_id <> checker_id),
    CHECK (valid_until > created_at),
    CHECK (capability NOT IN ('SHOP_LOCATION_SUBMIT','DELIVERY_POLICY_PUBLISH','DELIVERY_POLICY_REVOKE') OR required_role='MANAGER'),
    CHECK (capability <> 'DESTINATION_LOCATION_REVIEW' OR required_role IN ('MANAGER','SALES_STAFF'))
);
CREATE UNIQUE INDEX uq_delivery_active_grant ON delivery_authority_grants(subject_id,scope_id,capability) WHERE revoked_at IS NULL;
CREATE TABLE delivery_locations (
    id UUID PRIMARY KEY,
    scope_id UUID NOT NULL REFERENCES delivery_authority_scopes(id) ON DELETE RESTRICT,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('SHOP','DESTINATION')),
    owner_id UUID REFERENCES users(id) ON DELETE RESTRICT,
    maker_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    assigned_reviewer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    current_revision_id UUID NOT NULL,
    current_review_id UUID,
    CHECK ((kind='SHOP' AND owner_id IS NULL) OR (kind='DESTINATION' AND owner_id=maker_id)),
    CHECK (assigned_reviewer_id <> maker_id),
    UNIQUE(id,scope_id),
    UNIQUE(id,owner_id)
);
CREATE UNIQUE INDEX uq_delivery_one_shop ON delivery_locations(scope_id) WHERE kind='SHOP';
CREATE TABLE delivery_location_revisions (
    id UUID PRIMARY KEY,
    location_id UUID NOT NULL REFERENCES delivery_locations(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    content_mac CHAR(128) NOT NULL CHECK (content_mac ~ '^[0-9a-f]{128}$'),
    created_by UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(id,location_id)
);
ALTER TABLE delivery_locations ADD CONSTRAINT fk_delivery_current_revision FOREIGN KEY(current_revision_id,id)
    REFERENCES delivery_location_revisions(id,location_id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE delivery_location_payloads (
    revision_id UUID PRIMARY KEY REFERENCES delivery_location_revisions(id) ON DELETE RESTRICT,
    ciphertext BYTEA,
    policy_ref VARCHAR(120) NOT NULL CHECK (policy_ref ~ '^[A-Za-z0-9_.:-]{1,120}$'),
    redacted_at TIMESTAMPTZ,
    redacted_by UUID REFERENCES users(id) ON DELETE RESTRICT,
    CHECK ((ciphertext IS NOT NULL AND redacted_at IS NULL AND redacted_by IS NULL) OR
           (ciphertext IS NULL AND redacted_at IS NOT NULL AND redacted_by IS NOT NULL))
);
CREATE TABLE delivery_location_reviews (
    id UUID PRIMARY KEY,
    location_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    reviewer_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN ('ACCEPTED','NEEDS_EVIDENCE','REJECTED')),
    source_evidence_ref UUID NOT NULL,
    process_ref VARCHAR(120) NOT NULL CHECK (process_ref ~ '^[A-Za-z0-9_.:-]{1,120}$'),
    uncertainty_metres NUMERIC(18,9),
    valid_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(revision_id,location_id) REFERENCES delivery_location_revisions(id,location_id) ON DELETE RESTRICT,
    CHECK ((outcome='ACCEPTED' AND uncertainty_metres IS NOT NULL AND valid_until IS NOT NULL AND uncertainty_metres >= 0 AND valid_until > created_at) OR
           (outcome<>'ACCEPTED' AND uncertainty_metres IS NULL AND valid_until IS NULL)),
    UNIQUE(id,revision_id,location_id)
);
ALTER TABLE delivery_locations ADD CONSTRAINT fk_delivery_current_review FOREIGN KEY(current_review_id,current_revision_id,id)
    REFERENCES delivery_location_reviews(id,revision_id,location_id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE delivery_location_consents (
    id UUID PRIMARY KEY,
    location_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    review_id UUID NOT NULL,
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(review_id,owner_id),
    FOREIGN KEY(location_id,owner_id) REFERENCES delivery_locations(id,owner_id) ON DELETE RESTRICT,
    FOREIGN KEY(review_id,revision_id,location_id) REFERENCES delivery_location_reviews(id,revision_id,location_id) ON DELETE RESTRICT
);
CREATE TABLE delivery_policy_publications (
    id UUID PRIMARY KEY,
    scope_id UUID NOT NULL,
    location_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    review_id UUID NOT NULL,
    publisher_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scope_version BIGINT NOT NULL CHECK(scope_version > 0),
    free_radius_metres BIGINT NOT NULL CHECK(free_radius_metres=2000),
    maximum_radius_metres BIGINT NOT NULL CHECK(maximum_radius_metres=5000),
    step_metres BIGINT NOT NULL CHECK(step_metres=1000),
    fee_per_step_vnd BIGINT NOT NULL CHECK(fee_per_step_vnd=5000),
    model_id VARCHAR(120) NOT NULL CHECK (model_id='KARNEY_WGS84_GEOGRAPHICLIB_JAVA_2_1'),
    policy_ref VARCHAR(120) NOT NULL CHECK (policy_ref ~ '^[A-Za-z0-9_.:-]{1,120}$'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(location_id,scope_id) REFERENCES delivery_locations(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(review_id,revision_id,location_id) REFERENCES delivery_location_reviews(id,revision_id,location_id) ON DELETE RESTRICT,
    UNIQUE(id,scope_id,scope_version),
    UNIQUE(scope_id,scope_version)
);
ALTER TABLE delivery_authority_scopes ADD CONSTRAINT fk_delivery_active_publication FOREIGN KEY(active_publication_id,id,version)
    REFERENCES delivery_policy_publications(id,scope_id,scope_version) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE delivery_authority_revocations (
    id UUID PRIMARY KEY,
    location_id UUID NOT NULL REFERENCES delivery_locations(id) ON DELETE RESTRICT,
    review_id UUID REFERENCES delivery_location_reviews(id) ON DELETE RESTRICT,
    publication_id UUID REFERENCES delivery_policy_publications(id) ON DELETE RESTRICT,
    actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    cause VARCHAR(24) NOT NULL CHECK (cause IN ('REVIEW_REVOKED','POLICY_REVOKED','PAYLOAD_REDACTED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (num_nonnulls(review_id,publication_id)=1)
);
CREATE UNIQUE INDEX uq_delivery_review_revoked ON delivery_authority_revocations(review_id) WHERE review_id IS NOT NULL;
CREATE UNIQUE INDEX uq_delivery_publication_revoked ON delivery_authority_revocations(publication_id) WHERE publication_id IS NOT NULL;
CREATE TABLE delivery_authority_receipts (
    actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    operation VARCHAR(40) NOT NULL,
    scope_id UUID NOT NULL REFERENCES delivery_authority_scopes(id) ON DELETE RESTRICT,
    key_mac CHAR(128) NOT NULL CHECK(key_mac ~ '^[0-9a-f]{128}$'),
    request_mac CHAR(128) NOT NULL CHECK(request_mac ~ '^[0-9a-f]{128}$'),
    body_mac CHAR(128) NOT NULL CHECK(body_mac ~ '^[0-9a-f]{128}$'),
    result_id UUID NOT NULL,
    location_id UUID NOT NULL REFERENCES delivery_locations(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    result_version BIGINT NOT NULL CHECK(result_version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(actor_id,operation,scope_id,key_mac)
);
CREATE INDEX ix_delivery_receipt_quota ON delivery_authority_receipts(actor_id,created_at);

CREATE FUNCTION delivery_authority_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Authority history is immutable' USING ERRCODE='23514';
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['delivery_location_revisions','delivery_location_reviews','delivery_location_consents',
       'delivery_policy_publications','delivery_authority_revocations','delivery_authority_receipts'] LOOP
        EXECUTE format('CREATE TRIGGER immutable_history BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION delivery_authority_immutable()',t);
        EXECUTE format('CREATE TRIGGER immutable_history_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION delivery_authority_immutable()',t);
    END LOOP;
END; $$;
CREATE FUNCTION delivery_payload_redaction_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Payload requires audited redaction' USING ERRCODE='23514'; END IF;
    IF OLD.redacted_at IS NOT NULL OR NEW.revision_id<>OLD.revision_id OR NEW.policy_ref<>OLD.policy_ref
       OR NEW.ciphertext IS NOT NULL OR NEW.redacted_at IS NULL OR NEW.redacted_by IS NULL THEN
        RAISE EXCEPTION 'Only one-way payload redaction is allowed' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER redact_only BEFORE UPDATE OR DELETE ON delivery_location_payloads FOR EACH ROW EXECUTE FUNCTION delivery_payload_redaction_only();
CREATE TRIGGER redact_no_truncate BEFORE TRUNCATE ON delivery_location_payloads FOR EACH STATEMENT EXECUTE FUNCTION delivery_authority_immutable();
CREATE FUNCTION delivery_grant_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Grant history must be retained' USING ERRCODE='23514'; END IF;
    IF OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR
       (to_jsonb(NEW)-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'revoked_at') THEN
        RAISE EXCEPTION 'Only irreversible grant revocation is allowed' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER revoke_only BEFORE UPDATE OR DELETE ON delivery_authority_grants FOR EACH ROW EXECUTE FUNCTION delivery_grant_revoke_only();
CREATE TRIGGER grant_no_truncate BEFORE TRUNCATE ON delivery_authority_grants FOR EACH STATEMENT EXECUTE FUNCTION delivery_authority_immutable();

-- Cross-row historical identity constraints; application F1 locks serialize currentness.
CREATE FUNCTION delivery_validate_fact() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE loc delivery_locations; ev delivery_location_reviews; maker UUID;
BEGIN
    SELECT * INTO STRICT loc FROM delivery_locations WHERE id=NEW.location_id;
    IF NEW.revision_id<>loc.current_revision_id THEN RAISE EXCEPTION 'Stale authority revision' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='delivery_location_reviews' THEN
        SELECT created_by INTO maker FROM delivery_location_revisions WHERE id=NEW.revision_id;
        IF NEW.reviewer_id<>loc.assigned_reviewer_id OR NEW.reviewer_id=maker OR NEW.reviewer_id=loc.owner_id THEN
            RAISE EXCEPTION 'Invalid review separation' USING ERRCODE='23514';
        END IF;
    ELSE
        SELECT * INTO STRICT ev FROM delivery_location_reviews WHERE id=NEW.review_id;
        IF loc.current_review_id IS DISTINCT FROM NEW.review_id OR ev.outcome<>'ACCEPTED' OR ev.valid_until<=clock_timestamp()
          OR EXISTS(SELECT 1 FROM delivery_authority_revocations WHERE review_id=ev.id)
          OR NOT EXISTS(SELECT 1 FROM delivery_location_payloads WHERE revision_id=NEW.revision_id AND redacted_at IS NULL) THEN
            RAISE EXCEPTION 'Review not current and usable' USING ERRCODE='23514';
        END IF;
        IF TG_TABLE_NAME='delivery_location_consents' THEN
            IF loc.kind<>'DESTINATION' OR NEW.owner_id IS DISTINCT FROM loc.owner_id THEN
                RAISE EXCEPTION 'Consent owner mismatch' USING ERRCODE='23514';
            END IF;
        ELSE
            SELECT created_by INTO maker FROM delivery_location_revisions WHERE id=NEW.revision_id;
            IF loc.kind<>'SHOP' OR NEW.publisher_id=maker THEN RAISE EXCEPTION 'Invalid policy separation' USING ERRCODE='23514'; END IF;
        END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER validate_review BEFORE INSERT ON delivery_location_reviews FOR EACH ROW EXECUTE FUNCTION delivery_validate_fact();
CREATE TRIGGER validate_consent BEFORE INSERT ON delivery_location_consents FOR EACH ROW EXECUTE FUNCTION delivery_validate_fact();
CREATE TRIGGER validate_publication BEFORE INSERT ON delivery_policy_publications FOR EACH ROW EXECUTE FUNCTION delivery_validate_fact();
CREATE FUNCTION delivery_root_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id<>OLD.id OR NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Invalid authority root version' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='delivery_locations' THEN
        IF (NEW.scope_id,NEW.kind,NEW.owner_id,NEW.maker_id,NEW.assigned_reviewer_id) IS DISTINCT FROM
           (OLD.scope_id,OLD.kind,OLD.owner_id,OLD.maker_id,OLD.assigned_reviewer_id) THEN
            RAISE EXCEPTION 'Immutable authority ownership' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER scope_version BEFORE UPDATE ON delivery_authority_scopes FOR EACH ROW EXECUTE FUNCTION delivery_root_identity();
CREATE TRIGGER location_version BEFORE UPDATE ON delivery_locations FOR EACH ROW EXECUTE FUNCTION delivery_root_identity();
