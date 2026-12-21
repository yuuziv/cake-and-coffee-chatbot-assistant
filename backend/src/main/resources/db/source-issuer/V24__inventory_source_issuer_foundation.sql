-- Explicit engineering extension, NOT in normal Flyway locations. No enrollment or activation seed.
-- V1--V11 and optional V12--V23 remain byte-identical. Only reviewed V11+V24 is admitted by this issuer.
CREATE TABLE inventory_source_authorities (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id),
 subject_id UUID NOT NULL REFERENCES users(id),
 capability TEXT NOT NULL CHECK(capability IN ('SOURCE_RECORD_V1','SOURCE_APPROVE_V1')),
 issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), enrollment_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND valid_until>created_at),
 UNIQUE(id,scope_id,subject_id,issued_epoch)
);
-- No grant writer. Enrollment UUID alone is NOT authority: mandatory trust port validates it.
CREATE FUNCTION inventory_source_authority_revoke() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Source authority retained' USING ERRCODE='23514'; END IF;
 IF (NEW.id,NEW.scope_id,NEW.subject_id,NEW.capability,NEW.issued_epoch,NEW.enrollment_ref,NEW.created_at,NEW.valid_until)
 IS DISTINCT FROM (OLD.id,OLD.scope_id,OLD.subject_id,OLD.capability,OLD.issued_epoch,OLD.enrollment_ref,OLD.created_at,OLD.valid_until)
 OR OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR (NOT isfinite(NEW.revoked_at) OR NEW.revoked_at<OLD.created_at OR NEW.revoked_at>clock_timestamp())
 THEN RAISE EXCEPTION 'Only irreversible revocation allowed' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER inventory_source_authority_revoke BEFORE UPDATE OR DELETE ON inventory_source_authorities
 FOR EACH ROW EXECUTE FUNCTION inventory_source_authority_revoke();
CREATE TRIGGER inventory_source_authority_no_truncate BEFORE TRUNCATE ON inventory_source_authorities
 FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE TABLE inventory_source_submissions (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id),
 party_ref UUID NOT NULL, occurrence_ref UUID NOT NULL, physical_line_ref UUID NOT NULL,
 body TEXT NOT NULL CHECK(length(body) BETWEEN 1 AND 8192),
 recorder_id UUID NOT NULL, recorder_epoch BIGINT NOT NULL, recorder_authority UUID NOT NULL,
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(recorder_authority,scope_id,recorder_id,recorder_epoch)
 REFERENCES inventory_source_authorities(id,scope_id,subject_id,issued_epoch),
 UNIQUE(scope_id,party_ref,occurrence_ref), UNIQUE(scope_id,physical_line_ref),
 UNIQUE(id,scope_id,recorder_id)
);
CREATE TABLE inventory_source_approvals (
 submission_id UUID PRIMARY KEY, scope_id UUID NOT NULL, recorder_id UUID NOT NULL,
 verifier_id UUID NOT NULL, verifier_epoch BIGINT NOT NULL, verifier_authority UUID NOT NULL,
 source_id UUID NOT NULL UNIQUE, approved_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(recorder_id<>verifier_id),
 FOREIGN KEY(submission_id,scope_id,recorder_id) REFERENCES inventory_source_submissions(id,scope_id,recorder_id),
 FOREIGN KEY(verifier_authority,scope_id,verifier_id,verifier_epoch)
 REFERENCES inventory_source_authorities(id,scope_id,subject_id,issued_epoch),
 FOREIGN KEY(source_id,scope_id) REFERENCES inventory_sources(id,scope_id)
);
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['inventory_source_submissions','inventory_source_approvals'] LOOP
  EXECUTE format('CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION inventory_immutable()',t);
  EXECUTE format('CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable()',t);
 END LOOP;
END; $$;
-- Deferred closure: approval, exact V7 materialization and audit must commit together.
CREATE FUNCTION inventory_source_approval_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r inventory_source_submissions; a inventory_source_approvals; c JSONB;
BEGIN
 SELECT * INTO STRICT a FROM inventory_source_approvals WHERE submission_id=NEW.submission_id;
 SELECT * INTO STRICT r FROM inventory_source_submissions WHERE id=a.submission_id;
 c=r.body::jsonb;
 IF NOT EXISTS(SELECT 1 FROM inventory_source_authorities WHERE id=r.recorder_authority AND capability='SOURCE_RECORD_V1')
 OR NOT EXISTS(SELECT 1 FROM inventory_source_authorities WHERE id=a.verifier_authority AND capability='SOURCE_APPROVE_V1')
 OR NOT EXISTS(SELECT 1 FROM inventory_sources s WHERE s.id=a.source_id AND s.scope_id=r.scope_id
    AND s.kind='EXTERNAL_DELIVERY' AND s.line_count=1 AND s.party_ref=r.party_ref AND s.occurrence_ref=r.occurrence_ref
    AND s.evidence_ref=(c->>'evidence')::uuid AND s.received_at=(c->>'receivedAt')::timestamptz
    AND s.valid_until=(c->>'validUntil')::timestamptz)
 OR (SELECT count(*) FROM inventory_source_documents WHERE source_id=a.source_id)<>1
 OR NOT EXISTS(SELECT 1 FROM inventory_source_documents WHERE source_id=a.source_id AND document_ref=(c->>'document')::uuid)
 OR (SELECT count(*) FROM inventory_source_lines WHERE source_id=a.source_id)<>1
 OR NOT EXISTS(SELECT 1 FROM inventory_source_lines l WHERE l.source_id=a.source_id AND l.physical_line_ref=r.physical_line_ref
    AND l.line_ref=(c->>'line')::uuid AND l.location_id=(c->>'location')::uuid AND l.ingredient_id=(c->>'ingredient')::uuid
    AND l.unit_id=(c->>'unit')::uuid AND l.quantity=(c->>'quantity')::numeric AND l.batch_ref=(c->>'batch')::uuid
    AND l.evidence_ref=(c->>'evidence')::uuid AND l.expires_at=(c->>'expiresAt')::timestamptz)
 OR (SELECT count(*) FROM audit_events WHERE resource_type='INVENTORY_SOURCE_SUBMISSION' AND resource_ref=r.id::text
    AND actor_ref=a.verifier_id::text AND action='INVENTORY_SOURCE_APPROVED' AND outcome='SUCCESS')<>1
 THEN RAISE EXCEPTION 'Incomplete source approval' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER inventory_source_approval_complete AFTER INSERT ON inventory_source_approvals
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_source_approval_complete();
CREATE FUNCTION inventory_source_document_closed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM inventory_source_approvals WHERE source_id=NEW.source_id) THEN
 RAISE EXCEPTION 'Approved document set closed' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER inventory_source_document_closed BEFORE INSERT ON inventory_source_documents
 FOR EACH ROW EXECUTE FUNCTION inventory_source_document_closed();
-- Also check at commit: an INSERT begun before approval must not append a late document.
CREATE FUNCTION inventory_source_document_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM inventory_source_approvals WHERE source_id=NEW.source_id)
 AND (SELECT count(*) FROM inventory_source_documents WHERE source_id=NEW.source_id)<>1 THEN
 RAISE EXCEPTION 'Approved document set closed' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER inventory_source_document_complete AFTER INSERT ON inventory_source_documents
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_source_document_complete();
