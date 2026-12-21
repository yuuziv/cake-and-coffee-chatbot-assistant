-- Refuse optional/future/drifted predecessor schemas before creating any binding objects.
DO $source_trust_predecessor$ DECLARE actual JSONB; expected JSONB := '{
  "objects": 3434,
  "pgMajor": 17,
  "protocol": "INVENTORY_SOURCE_ISSUER_FOUNDATION_V24",
  "migrations": [
    [
      1,
      "1",
      "SQL",
      "V1__create_audit_events.sql",
      -1978509494,
      true
    ],
    [
      2,
      "2",
      "SQL",
      "V2__identity_and_security_audit.sql",
      -604551163,
      true
    ],
    [
      3,
      "3",
      "SQL",
      "V3__catalog_and_recipe_versions.sql",
      448890168,
      true
    ],
    [
      4,
      "4",
      "SQL",
      "V4__session_carts.sql",
      554630179,
      true
    ],
    [
      5,
      "5",
      "SQL",
      "V5__engineering_delivery_authority.sql",
      -278122209,
      true
    ],
    [
      6,
      "6",
      "SQL",
      "V6__engineering_delivery_quotes.sql",
      -465514007,
      true
    ],
    [
      7,
      "7",
      "SQL",
      "V7__engineering_inventory_core.sql",
      1975635919,
      true
    ],
    [
      8,
      "8",
      "SQL",
      "V8__engineering_resources_and_calendars.sql",
      397373465,
      true
    ],
    [
      9,
      "9",
      "SQL",
      "V9__engineering_pickup_admission.sql",
      -949819044,
      true
    ],
    [
      10,
      "10",
      "SQL",
      "V10__engineering_payment_intake.sql",
      -639879251,
      true
    ],
    [
      11,
      "11",
      "SQL",
      "V11__engineering_synthetic_settlement.sql",
      -710688227,
      true
    ],
    [
      12,
      "24",
      "SQL",
      "V24__inventory_source_issuer_foundation.sql",
      -1883981308,
      true
    ]
  ],
  "catalogSha256": [
    "40f5f0639dce619034dae9cf7652259130d4ed35d2d531ee838d9b627a556cac"
  ]
}'::jsonb;
BEGIN
 SELECT value::jsonb INTO actual FROM (
-- Read-only PG17 catalog contract. Names are normalized for owned test schemas.
WITH objects AS (
 SELECT jsonb_build_array('table', c.relname,c.relkind,c.relrowsecurity,c.relforcerowsecurity)::text AS value
 FROM pg_class c WHERE c.relnamespace=current_schema()::regnamespace AND c.relkind IN ('r','p','v','m','S') AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('column',c.relname,a.attname,a.attnum,format_type(a.atttypid,a.atttypmod),a.attnotnull,a.attidentity,a.attgenerated,pg_get_expr(d.adbin,d.adrelid))::text
 FROM pg_class c JOIN pg_attribute a ON a.attrelid=c.oid LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
 WHERE c.relnamespace=current_schema()::regnamespace AND c.relkind IN ('r','p') AND c.relname<>'flyway_schema_history' AND a.attnum>0 AND NOT a.attisdropped
 UNION ALL
 SELECT jsonb_build_array('constraint',c.relname,k.conname,k.contype,k.convalidated,k.condeferrable,k.condeferred,pg_get_constraintdef(k.oid))::text
 FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid WHERE c.relnamespace=current_schema()::regnamespace AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('trigger',c.relname,t.tgname,t.tgenabled,pg_get_triggerdef(t.oid))::text
 FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid WHERE c.relnamespace=current_schema()::regnamespace AND NOT t.tgisinternal
 UNION ALL
 SELECT jsonb_build_array('internal-trigger',c.relname,k.conname,t.tgtype,t.tgenabled,p.proname,t.tgdeferrable,t.tginitdeferred)::text
 FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_constraint k ON k.oid=t.tgconstraint JOIN pg_proc p ON p.oid=t.tgfoid
 WHERE c.relnamespace=current_schema()::regnamespace AND t.tgisinternal AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('function',p.proname,pg_get_function_identity_arguments(p.oid),pg_get_functiondef(p.oid))::text
 FROM pg_proc p WHERE p.pronamespace=current_schema()::regnamespace AND p.prokind='f'
 UNION ALL
 SELECT jsonb_build_array('index',c.relname,i.indisvalid,i.indisready,pg_get_indexdef(i.indexrelid))::text
 FROM pg_index i JOIN pg_class c ON c.oid=i.indrelid WHERE c.relnamespace=current_schema()::regnamespace AND c.relname<>'flyway_schema_history'
), normalized AS (
 SELECT replace(value,current_schema()||'.','@schema@.') AS value FROM objects
)
SELECT jsonb_build_object(
 'protocol',CASE WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='25') THEN 'INVENTORY_SOURCE_TRUST_FOUNDATION_V25'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='24') THEN 'INVENTORY_SOURCE_ISSUER_FOUNDATION_V24'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='23') THEN 'C1_DEMO_OWN_UNPAID_CANCELLATION_V23'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='22') THEN 'C1_DEMO_SCHEDULED_CAKE_WORK_V22'
  WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='21') THEN 'C1_DEMO_SCHEDULED_CAKE_ADMISSION_V21' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='20') THEN 'C1_DEMO_OWNER_REPORTS_V20' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='19') THEN 'C1_DEMO_DELIVERY_OUTCOMES_V19' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='18') THEN 'C1_DEMO_DELIVERY_DISPATCH_V18' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='17') THEN 'C1_DEMO_DELIVERY_ADMISSION_V17' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='16') THEN 'C1_DEMO_VERIFIED_PICKUP_V16' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='15') THEN 'C1_DEMO_MATERIAL_WORK_V15' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='14') THEN 'C1_DEMO_ASSIGNED_WORK_V14' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='13') THEN 'C1_DEMO_OPERATIONS_V13' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='12') THEN 'SYNTHETIC_NO_EXECUTION_V12_SIM_REFUNDS_1' ELSE 'SYNTHETIC_NO_EXECUTION_V11_EXACT_1' END,
 'pgMajor',current_setting('server_version_num')::int/10000,
 'objects', (SELECT count(*) FROM normalized),
 'catalogSha256', (SELECT encode(sha256(convert_to(string_agg(value,E'\n' ORDER BY value COLLATE "C"),'UTF8')),'hex') FROM normalized),
 'migrations',(SELECT jsonb_agg(jsonb_build_array(installed_rank,version,type,script,checksum,success) ORDER BY installed_rank) FROM flyway_schema_history
 WHERE NOT (installed_rank=0 AND version IS NULL AND type='SCHEMA' AND description='<< Flyway Schema Creation >>'
 AND script='"'||current_schema()||'"' AND checksum IS NULL AND success))
)::text
 ) AS observed(value);
 IF actual->'protocol'<>expected->'protocol' OR actual->'pgMajor'<>expected->'pgMajor'
 OR actual->'objects'<>expected->'objects' OR actual->'migrations'<>expected->'migrations'
 OR NOT (expected->'catalogSha256' @> jsonb_build_array(actual->>'catalogSha256'))
 THEN RAISE EXCEPTION 'Exact V11+V24 predecessor required' USING ERRCODE='23514'; END IF;
END; $source_trust_predecessor$;
-- Explicit V11+V24+V25 engineering extension only. No bootstrap, grant, provider or activation seed.
-- Append-only proof revisions; current heads advance monotonically and never overwrite history.
CREATE TABLE inventory_issuer_store_identities (
 scope_id UUID PRIMARY KEY REFERENCES inventory_scopes(id), store_ref UUID NOT NULL UNIQUE,
 UNIQUE(scope_id,store_ref)
);
CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON inventory_issuer_store_identities FOR EACH ROW EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_store_identities FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE TABLE inventory_issuer_stores (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id), revision BIGINT NOT NULL CHECK(revision>0),
 store_ref UUID NOT NULL, owner_account UUID NOT NULL REFERENCES users(id), owner_person UUID NOT NULL,
 owner_epoch BIGINT NOT NULL CHECK(owner_epoch>=0), root_ref UUID NOT NULL, approval_ref UUID NOT NULL,
 status TEXT NOT NULL CHECK(status IN ('ACTIVE','REVOKED')), valid_from TIMESTAMPTZ NOT NULL,
 valid_until TIMESTAMPTZ NOT NULL, UNIQUE(scope_id,revision), UNIQUE(id,scope_id,revision),
 FOREIGN KEY(scope_id,store_ref) REFERENCES inventory_issuer_store_identities(scope_id,store_ref),
 CHECK(isfinite(valid_from) AND isfinite(valid_until) AND valid_until>valid_from)
);
CREATE TABLE inventory_issuer_people (
 id UUID PRIMARY KEY, account_id UUID NOT NULL REFERENCES users(id), revision BIGINT NOT NULL CHECK(revision>0),
 person_ref UUID NOT NULL, issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), proof_ref UUID NOT NULL,
 status TEXT NOT NULL CHECK(status IN ('ACTIVE','REVOKED')), valid_from TIMESTAMPTZ NOT NULL, valid_until TIMESTAMPTZ NOT NULL,
 UNIQUE(account_id,revision), UNIQUE(id,account_id,revision),
 CHECK(isfinite(valid_from) AND isfinite(valid_until) AND valid_until>valid_from)
);
CREATE TABLE inventory_issuer_memberships (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES inventory_scopes(id), account_id UUID NOT NULL REFERENCES users(id),
 capability TEXT NOT NULL CHECK(capability IN ('SOURCE_RECORD_V1','SOURCE_APPROVE_V1')), revision BIGINT NOT NULL CHECK(revision>0),
 store_enrollment UUID NOT NULL REFERENCES inventory_issuer_stores(id), person_binding UUID NOT NULL REFERENCES inventory_issuer_people(id),
 approved_by UUID NOT NULL REFERENCES users(id), approval_ref UUID NOT NULL,
 status TEXT NOT NULL CHECK(status IN ('ACTIVE','REVOKED')), valid_from TIMESTAMPTZ NOT NULL, valid_until TIMESTAMPTZ NOT NULL,
 CHECK(approved_by<>account_id), CHECK(isfinite(valid_from) AND isfinite(valid_until) AND valid_until>valid_from),
 UNIQUE(scope_id,account_id,capability,revision), UNIQUE(id,scope_id,account_id,capability,revision)
);
CREATE TABLE inventory_issuer_evidence (
 id UUID PRIMARY KEY, evidence_ref UUID NOT NULL, scope_id UUID NOT NULL REFERENCES inventory_scopes(id), revision BIGINT NOT NULL CHECK(revision>0),
 store_enrollment UUID NOT NULL REFERENCES inventory_issuer_stores(id), body TEXT NOT NULL CHECK(length(body) BETWEEN 1 AND 8192),
 custody_ref UUID NOT NULL, integrity_sha256 CHAR(64) NOT NULL CHECK(integrity_sha256 ~ '^[a-f0-9]{64}$'),
 recorder_membership UUID NOT NULL REFERENCES inventory_issuer_memberships(id), observation_ref UUID NOT NULL, observed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(observed_at)),
 verifier_membership UUID REFERENCES inventory_issuer_memberships(id), verification_ref UUID, verified_at TIMESTAMPTZ,
 status TEXT NOT NULL CHECK(status IN ('OBSERVED','VERIFIED','REVOKED')), valid_from TIMESTAMPTZ NOT NULL, valid_until TIMESTAMPTZ NOT NULL,
 CHECK(isfinite(valid_from) AND isfinite(valid_until) AND valid_until>valid_from),
 CHECK((verifier_membership IS NULL AND verification_ref IS NULL AND verified_at IS NULL AND status<>'VERIFIED') OR
 (verifier_membership IS NOT NULL AND verification_ref IS NOT NULL AND verified_at IS NOT NULL AND isfinite(verified_at) AND verified_at>=observed_at)),
 CHECK(verifier_membership IS NULL OR verifier_membership<>recorder_membership),
 UNIQUE(evidence_ref,revision), UNIQUE(id,evidence_ref,revision)
);
CREATE TABLE inventory_issuer_store_heads (
 scope_id UUID PRIMARY KEY, version_id UUID NOT NULL, revision BIGINT NOT NULL,
 FOREIGN KEY(version_id,scope_id,revision) REFERENCES inventory_issuer_stores(id,scope_id,revision)
);
CREATE TABLE inventory_issuer_person_heads (
 account_id UUID PRIMARY KEY, version_id UUID NOT NULL, revision BIGINT NOT NULL,
 FOREIGN KEY(version_id,account_id,revision) REFERENCES inventory_issuer_people(id,account_id,revision)
);
CREATE TABLE inventory_issuer_membership_heads (
 scope_id UUID NOT NULL, account_id UUID NOT NULL, capability TEXT NOT NULL, version_id UUID NOT NULL, revision BIGINT NOT NULL,
 PRIMARY KEY(scope_id,account_id,capability),
 FOREIGN KEY(version_id,scope_id,account_id,capability,revision) REFERENCES inventory_issuer_memberships(id,scope_id,account_id,capability,revision)
);
CREATE TABLE inventory_issuer_evidence_heads (
 evidence_ref UUID PRIMARY KEY, version_id UUID NOT NULL, revision BIGINT NOT NULL,
 FOREIGN KEY(version_id,evidence_ref,revision) REFERENCES inventory_issuer_evidence(id,evidence_ref,revision)
);
CREATE FUNCTION inventory_issuer_head_advance() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN
  IF NEW.revision<>1 THEN RAISE EXCEPTION 'Initial proof revision required' USING ERRCODE='23514'; END IF;
 ELSIF TG_OP='UPDATE' THEN
  IF NEW.revision<>OLD.revision+1 OR (to_jsonb(NEW)-'version_id'-'revision') IS DISTINCT FROM (to_jsonb(OLD)-'version_id'-'revision')
  THEN RAISE EXCEPTION 'Monotonic proof head required' USING ERRCODE='23514'; END IF;
 ELSE RAISE EXCEPTION 'Proof head retained' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
-- Every imported proof revision (including revocations/re-enrollments) needs transactional audit.
-- Audit proves recorded history, NOT independent ownership, identity or physical delivery.
CREATE FUNCTION inventory_issuer_revision_audit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF (SELECT count(*) FROM audit_events WHERE resource_type='INVENTORY_ISSUER_PROOF' AND resource_ref=NEW.id::text
     AND action='INVENTORY_ISSUER_PROOF_RECORDED' AND outcome='SUCCESS')<>1
 THEN RAISE EXCEPTION 'Proof audit required' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON inventory_issuer_stores FOR EACH ROW EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_stores FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE CONSTRAINT TRIGGER inventory_issuer_revision_audit AFTER INSERT ON inventory_issuer_stores DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_issuer_revision_audit();
CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON inventory_issuer_people FOR EACH ROW EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_people FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE CONSTRAINT TRIGGER inventory_issuer_revision_audit AFTER INSERT ON inventory_issuer_people DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_issuer_revision_audit();
CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON inventory_issuer_memberships FOR EACH ROW EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_memberships FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE CONSTRAINT TRIGGER inventory_issuer_revision_audit AFTER INSERT ON inventory_issuer_memberships DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_issuer_revision_audit();
CREATE TRIGGER inventory_immutable BEFORE UPDATE OR DELETE ON inventory_issuer_evidence FOR EACH ROW EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_evidence FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE CONSTRAINT TRIGGER inventory_issuer_revision_audit AFTER INSERT ON inventory_issuer_evidence DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_issuer_revision_audit();
CREATE TRIGGER inventory_issuer_head_advance BEFORE INSERT OR UPDATE OR DELETE ON inventory_issuer_store_heads FOR EACH ROW EXECUTE FUNCTION inventory_issuer_head_advance();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_store_heads FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_issuer_head_advance BEFORE INSERT OR UPDATE OR DELETE ON inventory_issuer_person_heads FOR EACH ROW EXECUTE FUNCTION inventory_issuer_head_advance();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_person_heads FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_issuer_head_advance BEFORE INSERT OR UPDATE OR DELETE ON inventory_issuer_membership_heads FOR EACH ROW EXECUTE FUNCTION inventory_issuer_head_advance();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_membership_heads FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
CREATE TRIGGER inventory_issuer_head_advance BEFORE INSERT OR UPDATE OR DELETE ON inventory_issuer_evidence_heads FOR EACH ROW EXECUTE FUNCTION inventory_issuer_head_advance();
CREATE TRIGGER inventory_no_truncate BEFORE TRUNCATE ON inventory_issuer_evidence_heads FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable();
