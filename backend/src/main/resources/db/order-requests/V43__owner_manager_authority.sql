-- Explicit business authority, empty by default. No user/role/Owner is inferred or seeded.
CREATE TABLE store_owners (
 store_id UUID PRIMARY KEY REFERENCES order_request_single_store(store_id),
 user_id UUID NOT NULL UNIQUE REFERENCES users(id),
 evidence_reference TEXT NOT NULL CHECK(length(btrim(evidence_reference)) BETWEEN 3 AND 240),
 operator_reference TEXT NOT NULL CHECK(length(btrim(operator_reference)) BETWEEN 3 AND 240),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER store_owner_immutable BEFORE UPDATE OR DELETE ON store_owners FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER store_owner_no_truncate BEFORE TRUNCATE ON store_owners FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE TABLE store_manager_grants (
 store_id UUID NOT NULL REFERENCES store_owners(store_id), user_id UUID NOT NULL REFERENCES users(id),
 owner_id UUID NOT NULL REFERENCES users(id),active BOOLEAN NOT NULL,ceiling TEXT[] NOT NULL,
 valid_until TIMESTAMPTZ NOT NULL,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(store_id,user_id),CHECK(user_id<>owner_id),
 CHECK(ceiling <@ ARRAY['can_stock_read','can_stock_write','can_accept','can_decline','can_cash','can_manage_queue','can_prepare','can_handover','can_deliver']::TEXT[])
);
CREATE TABLE store_job_grants (
 store_id UUID NOT NULL REFERENCES store_owners(store_id),user_id UUID NOT NULL REFERENCES users(id),capability TEXT NOT NULL,
 issuer_id UUID NOT NULL REFERENCES users(id),active BOOLEAN NOT NULL,protected BOOLEAN NOT NULL,
 valid_until TIMESTAMPTZ NOT NULL,version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 PRIMARY KEY(store_id,user_id,capability),
 CHECK(capability IN('can_stock_read','can_stock_write','can_accept','can_decline','can_cash','can_manage_queue','can_prepare','can_handover','can_deliver'))
);
CREATE TABLE store_authority_events (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES store_owners(store_id),actor_id UUID NOT NULL REFERENCES users(id),
 subject_id UUID NOT NULL REFERENCES users(id),kind TEXT NOT NULL,version BIGINT NOT NULL,reason TEXT NOT NULL,
 details JSONB NOT NULL,created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER store_authority_event_immutable BEFORE UPDATE OR DELETE ON store_authority_events FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER store_authority_event_no_truncate BEFORE TRUNCATE ON store_authority_events FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE FUNCTION store_is_owner(subject UUID,shop UUID) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM store_owners o JOIN users u ON u.id=o.user_id
 JOIN order_request_single_store s ON s.store_id=o.store_id AND s.active
 JOIN order_request_staff_memberships m ON m.user_id=o.user_id AND m.store_id=o.store_id AND m.active
 WHERE o.user_id=subject AND o.store_id=shop AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL)
$$;
CREATE FUNCTION store_job_permission(subject UUID,requested TEXT) RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=subject AND p.code=requested)
 OR EXISTS(SELECT 1 FROM store_job_grants g
 JOIN order_request_staff_memberships m ON m.user_id=g.user_id AND m.store_id=g.store_id AND m.active
 JOIN order_request_single_store s ON s.store_id=g.store_id AND s.active
 JOIN users u ON u.id=g.user_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
 WHERE g.user_id=subject AND g.active AND g.valid_until>clock_timestamp() AND coalesce((to_jsonb(m)->>g.capability)::BOOLEAN,false)
 AND (store_is_owner(g.issuer_id,g.store_id) OR EXISTS(SELECT 1 FROM store_manager_grants mg JOIN users mu ON mu.id=mg.user_id AND mu.status='ACTIVE' AND mu.email_verified_at IS NOT NULL JOIN order_request_staff_memberships mm ON mm.user_id=mg.user_id AND mm.store_id=mg.store_id AND mm.active WHERE mg.store_id=g.store_id AND mg.user_id=g.issuer_id AND mg.active AND mg.valid_until>clock_timestamp() AND g.capability=ANY(mg.ceiling) AND store_is_owner(mg.owner_id,mg.store_id)))
 AND requested=ANY(CASE
 WHEN g.capability IN('can_stock_read','can_stock_write') THEN ARRAY['INVENTORY_MANAGE','INVENTORY_ADJUSTMENT_REQUEST']
 WHEN g.capability IN('can_accept','can_decline','can_cash','can_manage_queue') THEN ARRAY['ORDER_STORE_READ','ORDER_CONFIRM']
 WHEN g.capability='can_prepare' THEN ARRAY['PRODUCTION_ASSIGNED_READ','PRODUCTION_ASSIGNED_UPDATE']
 WHEN g.capability='can_handover' THEN ARRAY['PICKUP_HANDOVER']
 WHEN g.capability='can_deliver' THEN ARRAY['DELIVERY_ASSIGNED_READ','DELIVERY_ASSIGNED_UPDATE'] ELSE ARRAY[]::TEXT[] END))
$$;
CREATE FUNCTION store_protected_identity() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' OR NEW.status IS DISTINCT FROM OLD.status THEN
 IF EXISTS(SELECT 1 FROM store_owners WHERE user_id=OLD.id) OR EXISTS(SELECT 1 FROM store_manager_grants WHERE user_id=OLD.id AND active)
 THEN RAISE EXCEPTION 'Protected business identity' USING ERRCODE='23514';END IF;END IF;
 IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;END $$;
CREATE TRIGGER store_protected_identity BEFORE UPDATE OR DELETE ON users FOR EACH ROW EXECUTE FUNCTION store_protected_identity();
CREATE FUNCTION store_manager_revision() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.store_id<>OLD.store_id OR NEW.user_id<>OLD.user_id OR NEW.owner_id<>OLD.owner_id OR NEW.version<>OLD.version+1
 THEN RAISE EXCEPTION 'Protected manager grant revision' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER store_manager_revision BEFORE UPDATE ON store_manager_grants FOR EACH ROW EXECUTE FUNCTION store_manager_revision();
CREATE TRIGGER store_manager_no_delete BEFORE DELETE ON store_manager_grants FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE INDEX store_job_issuer ON store_job_grants(issuer_id,store_id) WHERE active;
