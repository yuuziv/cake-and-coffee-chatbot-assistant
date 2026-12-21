-- Optional read-only Owner reporting authority. No grants/accounts/activation are seeded.
CREATE TABLE owner_report_grants (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0),
 approval_ref UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))
);
CREATE INDEX owner_report_current_grant ON owner_report_grants(scope_id,subject_id) WHERE revoked_at IS NULL;
CREATE FUNCTION owner_report_grant_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' OR OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR
 (to_jsonb(NEW)-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'revoked_at') THEN
 RAISE EXCEPTION 'Report authority is retained; revoke once only' USING ERRCODE='23514';END IF;RETURN NEW;
END;$$;
CREATE TRIGGER owner_report_grant_revoke_only BEFORE UPDATE OR DELETE ON owner_report_grants FOR EACH ROW EXECUTE FUNCTION owner_report_grant_revoke_only();
CREATE TRIGGER owner_report_no_truncate BEFORE TRUNCATE ON owner_report_grants FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
