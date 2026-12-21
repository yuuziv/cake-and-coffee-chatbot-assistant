-- No Owner inferred or seeded. Existing bindings must enroll again; mailbox proof != ownership.
ALTER TABLE store_owners ADD CONSTRAINT store_owner_pair UNIQUE(store_id,user_id);
CREATE TABLE owner_security (
 user_id UUID PRIMARY KEY,store_id UUID NOT NULL,
 state TEXT NOT NULL DEFAULT 'PENDING_OWNER_ENROLLMENT' CHECK(state IN('PENDING_OWNER_ENROLLMENT','PENDING_EMAIL_VERIFICATION','ACTIVE','RECOVERY_LOCKED')),
 verified_email TEXT,bootstrap_ready BOOLEAN NOT NULL DEFAULT false,bootstrap_operator TEXT,temporary_password BOOLEAN NOT NULL DEFAULT true,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 active_op UUID,recovery_generation UUID,updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(store_id,user_id) REFERENCES store_owners(store_id,user_id),
 CHECK(state NOT IN('ACTIVE','RECOVERY_LOCKED') OR verified_email IS NOT NULL AND NOT temporary_password AND bootstrap_ready)
);
INSERT INTO owner_security(user_id,store_id) SELECT user_id,store_id FROM store_owners;
CREATE FUNCTION owner_security_initialize() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO owner_security(user_id,store_id) VALUES(NEW.user_id,NEW.store_id);RETURN NEW;END $$;
CREATE TRIGGER owner_security_initialize AFTER INSERT ON store_owners FOR EACH ROW EXECUTE FUNCTION owner_security_initialize();
CREATE TABLE owner_recovery_codes (
 id UUID PRIMARY KEY,user_id UUID NOT NULL REFERENCES owner_security(user_id),generation UUID NOT NULL,
 verifier CHAR(64) NOT NULL UNIQUE CHECK(verifier ~ '^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),expires_at TIMESTAMPTZ NOT NULL,used_at TIMESTAMPTZ,
 CHECK(expires_at>created_at)
);
CREATE TABLE owner_security_ops (
 id UUID PRIMARY KEY,user_id UUID NOT NULL REFERENCES owner_security(user_id),kind TEXT NOT NULL CHECK(kind IN('ENROLL','CHANGE','CODES','RECOVER')),
 phase TEXT NOT NULL CHECK(phase IN('CURRENT','NEW','EMAIL')),
 status TEXT NOT NULL CHECK(status IN('SENT','DELIVERY_FAILED','USED','LOCKED','CANCELLED')),
 target_email TEXT NOT NULL,verifier CHAR(64) NOT NULL CHECK(verifier ~ '^[a-f0-9]{64}$'),session_hash CHAR(64) NOT NULL,
 issued_epoch BIGINT NOT NULL,issued_version BIGINT NOT NULL,attempts INT NOT NULL DEFAULT 0 CHECK(attempts BETWEEN 0 AND 5),
 proof_ref UUID REFERENCES owner_recovery_codes(id),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),expires_at TIMESTAMPTZ NOT NULL,
 CHECK(expires_at>created_at),CHECK(kind<>'RECOVER' OR proof_ref IS NOT NULL)
);
ALTER TABLE owner_security ADD CONSTRAINT owner_active_op FOREIGN KEY(active_op) REFERENCES owner_security_ops(id) DEFERRABLE INITIALLY DEFERRED;
CREATE INDEX owner_security_op_subject ON owner_security_ops(user_id,created_at DESC);
CREATE TABLE owner_security_rates (key_hash CHAR(64) NOT NULL,window_at TIMESTAMPTZ NOT NULL,attempts INT NOT NULL,PRIMARY KEY(key_hash,window_at));
CREATE INDEX owner_security_rate_expiry ON owner_security_rates(window_at);
CREATE TABLE owner_security_notices (
 id UUID PRIMARY KEY,user_id UUID NOT NULL REFERENCES owner_security(user_id),operation_id UUID NOT NULL REFERENCES owner_security_ops(id),
 recipient TEXT NOT NULL,status TEXT NOT NULL DEFAULT 'PENDING' CHECK(status IN('PENDING','SENT','FAILED')),
 attempts INT NOT NULL DEFAULT 0 CHECK(attempts BETWEEN 0 AND 3),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),UNIQUE(operation_id,recipient)
);
CREATE FUNCTION store_has_owner_binding(subject UUID,shop UUID) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM store_owners o JOIN users u ON u.id=o.user_id AND u.status='ACTIVE'
 JOIN order_request_single_store s ON s.store_id=o.store_id AND s.active
 JOIN order_request_staff_memberships m ON m.user_id=o.user_id AND m.store_id=o.store_id AND m.active
 WHERE o.user_id=subject AND o.store_id=shop)
$$;
CREATE OR REPLACE FUNCTION store_is_owner(subject UUID,shop UUID) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT store_has_owner_binding(subject,shop) AND EXISTS(SELECT 1 FROM owner_security s JOIN users u ON u.id=s.user_id
 WHERE s.user_id=subject AND s.store_id=shop AND s.state='ACTIVE' AND NOT s.temporary_password
 AND s.verified_email=u.email AND u.email_verified_at IS NOT NULL AND s.bootstrap_ready)
$$;
-- Email enrollment gates the acting Owner, not the independently valid business delegation root.
CREATE OR REPLACE FUNCTION store_job_permission(subject UUID,requested TEXT) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=subject AND p.code=requested)
 OR EXISTS(SELECT 1 FROM store_job_grants g
 JOIN order_request_staff_memberships m ON m.user_id=g.user_id AND m.store_id=g.store_id AND m.active
 JOIN order_request_single_store s ON s.store_id=g.store_id AND s.active
 JOIN users u ON u.id=g.user_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
 WHERE g.user_id=subject AND g.active AND g.valid_until>clock_timestamp() AND coalesce((to_jsonb(m)->>g.capability)::BOOLEAN,false)
 AND (store_has_owner_binding(g.issuer_id,g.store_id) OR EXISTS(SELECT 1 FROM store_manager_grants mg JOIN users mu ON mu.id=mg.user_id AND mu.status='ACTIVE' AND mu.email_verified_at IS NOT NULL JOIN order_request_staff_memberships mm ON mm.user_id=mg.user_id AND mm.store_id=mg.store_id AND mm.active WHERE mg.store_id=g.store_id AND mg.user_id=g.issuer_id AND mg.active AND mg.valid_until>clock_timestamp() AND g.capability=ANY(mg.ceiling) AND store_has_owner_binding(mg.owner_id,mg.store_id)))
 AND requested=ANY(CASE
 WHEN g.capability IN('can_stock_read','can_stock_write') THEN ARRAY['INVENTORY_MANAGE','INVENTORY_ADJUSTMENT_REQUEST']
 WHEN g.capability IN('can_accept','can_decline','can_cash','can_manage_queue') THEN ARRAY['ORDER_STORE_READ','ORDER_CONFIRM']
 WHEN g.capability='can_prepare' THEN ARRAY['PRODUCTION_ASSIGNED_READ','PRODUCTION_ASSIGNED_UPDATE']
 WHEN g.capability='can_handover' THEN ARRAY['PICKUP_HANDOVER']
 WHEN g.capability='can_deliver' THEN ARRAY['DELIVERY_ASSIGNED_READ','DELIVERY_ASSIGNED_UPDATE'] ELSE ARRAY[]::TEXT[] END))
$$;
CREATE FUNCTION owner_email_consistency() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE subject UUID; BEGIN
 IF TG_TABLE_NAME='users' THEN subject=NEW.id;ELSE subject=NEW.user_id;END IF;
 IF EXISTS(SELECT 1 FROM owner_security s JOIN users u ON u.id=s.user_id WHERE s.user_id=subject AND s.state='ACTIVE'
 AND (s.verified_email IS DISTINCT FROM u.email OR u.email_verified_at IS NULL OR s.temporary_password OR NOT s.bootstrap_ready))
 THEN RAISE EXCEPTION 'Owner email consistency required' USING ERRCODE='23514';END IF;RETURN NULL;END $$;
CREATE CONSTRAINT TRIGGER owner_email_consistency AFTER UPDATE ON users DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION owner_email_consistency();
CREATE CONSTRAINT TRIGGER owner_security_consistency AFTER INSERT OR UPDATE ON owner_security DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION owner_email_consistency();
-- Operator role is deliberately NOT created/granted here. Independent DBA approval is external.
CREATE FUNCTION owner_initial_provision(shop UUID,subject UUID,evidence TEXT,approval TEXT,initial_hash TEXT) RETURNS UUID LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE authorized BOOLEAN; BEGIN
 SELECT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='doancnpm_owner_provisioner') INTO authorized;
 IF NOT authorized THEN RAISE EXCEPTION 'Independent operator provisioning unavailable' USING ERRCODE='42501';END IF;
 IF NOT pg_has_role(session_user,'doancnpm_owner_provisioner','MEMBER') THEN RAISE EXCEPTION 'Independent operator authority required' USING ERRCODE='42501';END IF;
 IF evidence IS NULL OR approval IS NULL OR length(btrim(evidence)) NOT BETWEEN 3 AND 240 OR length(btrim(approval)) NOT BETWEEN 3 AND 160 THEN RAISE EXCEPTION 'Approval evidence required' USING ERRCODE='23514';END IF;
 IF initial_hash IS NULL OR initial_hash NOT LIKE '{argon2id}$argon2id$v=19$m=19456,t=2,p=1$%' OR length(initial_hash) NOT BETWEEN 90 AND 255 THEN RAISE EXCEPTION 'Reviewed independent initial credential required' USING ERRCODE='23514';END IF;
 PERFORM id FROM users WHERE id=subject AND status IN('ACTIVE','PENDING_VERIFICATION') FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'Eligible existing identity required' USING ERRCODE='23514';END IF;
 PERFORM store_id FROM order_request_single_store WHERE store_id=shop AND active FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'Configured store required' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM store_owners WHERE store_id<>shop OR user_id<>subject) OR EXISTS(SELECT 1 FROM owner_security WHERE user_id=subject AND bootstrap_ready)
 THEN RAISE EXCEPTION 'One-time immutable Owner binding required' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM order_request_staff_memberships WHERE user_id=subject AND (store_id<>shop OR NOT active)) THEN RAISE EXCEPTION 'Separately approved active membership required' USING ERRCODE='23514';END IF;
 -- Existing V43 Owner is protected from status writes; only a pending candidate needs activation.
 UPDATE users SET status='ACTIVE',password_hash=initial_hash,security_epoch=security_epoch+1,version=version+1 WHERE id=subject;
 INSERT INTO order_request_staff_memberships(user_id,store_id,active,assignment_note) VALUES(subject,shop,true,'Approved initial Owner enrollment only') ON CONFLICT(user_id) DO NOTHING;
 INSERT INTO store_owners(store_id,user_id,evidence_reference,operator_reference) VALUES(shop,subject,evidence,session_user||':'||approval) ON CONFLICT(store_id) DO NOTHING;
 UPDATE owner_security SET bootstrap_ready=true,bootstrap_operator=session_user||':'||approval,temporary_password=true,version=version+1 WHERE user_id=subject;
 INSERT INTO audit_events(actor_ref,action,resource_type,resource_ref,outcome,reason,trace_ref) VALUES('SYSTEM','OWNER_PROVISIONED','OWNER_SECURITY',subject::text,'SUCCESS','Independent database operator credential activation',gen_random_uuid()::text);
 RETURN subject;
END $$;
REVOKE ALL ON FUNCTION owner_initial_provision(UUID,UUID,TEXT,TEXT,TEXT) FROM PUBLIC;
