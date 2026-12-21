CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(120) NOT NULL,
    status VARCHAR(24) NOT NULL,
    email_verified_at TIMESTAMPTZ,
    security_epoch BIGINT NOT NULL DEFAULT 0 CHECK (security_epoch >= 0),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_users_email_normalized CHECK (email = lower(btrim(email)) AND email ~ '^[!-~]+$' AND position('@' in email) > 1),
    CONSTRAINT ck_users_password_hash CHECK (password_hash ~ '^\{bcrypt\}\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$'),
    CONSTRAINT ck_users_display_name CHECK (length(btrim(display_name)) > 0),
    CONSTRAINT ck_users_status CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'DISABLED'))
);
CREATE TABLE roles (
    id UUID PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE CHECK (length(btrim(code)) > 0)
);
CREATE TABLE permissions (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE CHECK (length(btrim(code)) > 0)
);
CREATE TABLE user_roles (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    role_id UUID NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX ix_user_roles_role ON user_roles(role_id);
CREATE TABLE role_permissions (
    role_id UUID NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    permission_id UUID NOT NULL REFERENCES permissions(id) ON DELETE RESTRICT,
    PRIMARY KEY (role_id, permission_id)
);
CREATE INDEX ix_role_permissions_permission ON role_permissions(permission_id);

CREATE TABLE identity_tokens (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    purpose VARCHAR(24) NOT NULL CHECK (purpose IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),
    token_hash VARCHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[a-f0-9]{64}$'),
    issued_epoch BIGINT NOT NULL CHECK (issued_epoch >= 0),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (expires_at > created_at)
);
CREATE UNIQUE INDEX uq_identity_token_unused ON identity_tokens(user_id, purpose) WHERE consumed_at IS NULL;

-- Legacy rows retain an unknown outcome; never invent historical success.
ALTER TABLE audit_events ADD COLUMN outcome VARCHAR(16) CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED'));
CREATE FUNCTION enforce_identity_audit_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Audit history is append-only' USING ERRCODE = '23514';
    END IF;
    IF NEW.outcome IS NULL THEN
        RAISE EXCEPTION 'New audit events require an outcome' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER audit_events_require_outcome BEFORE INSERT ON audit_events
    FOR EACH ROW EXECUTE FUNCTION enforce_identity_audit_history();
CREATE TRIGGER audit_events_append_only BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION enforce_identity_audit_history();
CREATE TRIGGER audit_events_no_truncate BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION enforce_identity_audit_history();

-- Deterministic UUID seeds; never seed accounts or credentials.
INSERT INTO roles(id, code) VALUES ('b10af789-6f1b-5eb1-98c2-9bf1cd54e747', 'CUSTOMER');
INSERT INTO roles(id, code) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', 'SALES_STAFF');
INSERT INTO roles(id, code) VALUES ('0c3a3653-70cf-5e7b-9060-a7a17de85fbf', 'BARISTA');
INSERT INTO roles(id, code) VALUES ('c4779bbb-aef7-5124-9e4f-8785a565bcce', 'BAKER');
INSERT INTO roles(id, code) VALUES ('82a6f8a4-028a-5f92-aded-5d81647c2d7b', 'INVENTORY_STAFF');
INSERT INTO roles(id, code) VALUES ('00e01ff9-bb33-502a-96b2-eb4b75d00913', 'DELIVERY_STAFF');
INSERT INTO roles(id, code) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', 'MANAGER');
INSERT INTO roles(id, code) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', 'SYSTEM_ADMIN');
INSERT INTO permissions(id, code) VALUES ('71091c7e-1fa6-5c1d-b506-0cea733fa10c', 'AUDIT_BUSINESS_READ');
INSERT INTO permissions(id, code) VALUES ('829f6778-6db2-5d52-bf16-02b83d0f015d', 'AUDIT_SYSTEM_READ');
INSERT INTO permissions(id, code) VALUES ('51986105-832b-59c1-9700-72a5e6533a0d', 'CATALOG_MANAGE');
INSERT INTO permissions(id, code) VALUES ('776b17d4-d246-59b4-8e47-a40243d75475', 'CHECKOUT_OWN_CREATE');
INSERT INTO permissions(id, code) VALUES ('9c173dde-8acc-559d-b19a-1620e5d68058', 'DELIVERY_ASSIGNED_UPDATE');
INSERT INTO permissions(id, code) VALUES ('4bbb3dd5-d6c0-54b5-9043-66f061493900', 'IDENTITY_ROLES_ASSIGN');
INSERT INTO permissions(id, code) VALUES ('3fb2e1a4-93da-5998-beaf-da61ae1b789d', 'IDENTITY_SELF_READ');
INSERT INTO permissions(id, code) VALUES ('685b870b-11be-5f29-8544-f51010f5aab7', 'IDENTITY_USERS_CREATE');
INSERT INTO permissions(id, code) VALUES ('aa725d90-347e-5c01-b69a-ff960a4a8613', 'IDENTITY_USERS_READ');
INSERT INTO permissions(id, code) VALUES ('1951cac7-e54d-5fcd-94a1-ac227d81391e', 'IDENTITY_USERS_STATUS');
INSERT INTO permissions(id, code) VALUES ('4638c1d3-6f77-5c35-9f25-4e776355fd9c', 'INVENTORY_ADJUSTMENT_APPROVE');
INSERT INTO permissions(id, code) VALUES ('da336e68-71f2-5cda-91dd-3005ff928a21', 'INVENTORY_ADJUSTMENT_REQUEST');
INSERT INTO permissions(id, code) VALUES ('1c06c941-4f89-5a01-b50f-b2418797909c', 'INVENTORY_MANAGE');
INSERT INTO permissions(id, code) VALUES ('bba95a8c-2ce6-5c5a-b746-c65b91f6d1cb', 'ORDER_CONFIRM');
INSERT INTO permissions(id, code) VALUES ('6aa9786d-cab7-5cdb-996f-425dc12d0ca8', 'ORDER_OWN_READ');
INSERT INTO permissions(id, code) VALUES ('4d393a4e-6dcc-5945-807c-55ce97daf5a8', 'ORDER_STORE_READ');
INSERT INTO permissions(id, code) VALUES ('15c583cd-5241-5461-a384-5973eeb76dfe', 'PICKUP_HANDOVER');
INSERT INTO permissions(id, code) VALUES ('3e258983-c21e-5b96-b4e7-8d3749e6c4eb', 'PRODUCTION_ASSIGNED_UPDATE');
INSERT INTO permissions(id, code) VALUES ('ce6bb183-12d8-51da-a47c-04b4307e87db', 'PROMOTION_MANAGE');
INSERT INTO permissions(id, code) VALUES ('8290783c-f2c2-5001-a922-7992bd01b91c', 'REFUND_APPROVE');
INSERT INTO permissions(id, code) VALUES ('f06ac793-404c-538a-92ab-5a6e75caa445', 'REFUND_REQUEST');
INSERT INTO permissions(id, code) VALUES ('7cf184fe-01f7-5017-b012-b029d3b2b3a0', 'REPORT_READ');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('b10af789-6f1b-5eb1-98c2-9bf1cd54e747', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('b10af789-6f1b-5eb1-98c2-9bf1cd54e747', '6aa9786d-cab7-5cdb-996f-425dc12d0ca8');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('b10af789-6f1b-5eb1-98c2-9bf1cd54e747', '776b17d4-d246-59b4-8e47-a40243d75475');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('b10af789-6f1b-5eb1-98c2-9bf1cd54e747', 'f06ac793-404c-538a-92ab-5a6e75caa445');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', '4d393a4e-6dcc-5945-807c-55ce97daf5a8');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', 'bba95a8c-2ce6-5c5a-b746-c65b91f6d1cb');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', '15c583cd-5241-5461-a384-5973eeb76dfe');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('89c5a9f2-cf13-5943-bd44-045c51462b4f', 'f06ac793-404c-538a-92ab-5a6e75caa445');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('0c3a3653-70cf-5e7b-9060-a7a17de85fbf', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('0c3a3653-70cf-5e7b-9060-a7a17de85fbf', '3e258983-c21e-5b96-b4e7-8d3749e6c4eb');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('c4779bbb-aef7-5124-9e4f-8785a565bcce', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('c4779bbb-aef7-5124-9e4f-8785a565bcce', '3e258983-c21e-5b96-b4e7-8d3749e6c4eb');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('82a6f8a4-028a-5f92-aded-5d81647c2d7b', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('82a6f8a4-028a-5f92-aded-5d81647c2d7b', '1c06c941-4f89-5a01-b50f-b2418797909c');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('82a6f8a4-028a-5f92-aded-5d81647c2d7b', 'da336e68-71f2-5cda-91dd-3005ff928a21');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('00e01ff9-bb33-502a-96b2-eb4b75d00913', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('00e01ff9-bb33-502a-96b2-eb4b75d00913', '9c173dde-8acc-559d-b19a-1620e5d68058');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '4d393a4e-6dcc-5945-807c-55ce97daf5a8');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', 'bba95a8c-2ce6-5c5a-b746-c65b91f6d1cb');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '3e258983-c21e-5b96-b4e7-8d3749e6c4eb');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '1c06c941-4f89-5a01-b50f-b2418797909c');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '4638c1d3-6f77-5c35-9f25-4e776355fd9c');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '9c173dde-8acc-559d-b19a-1620e5d68058');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '15c583cd-5241-5461-a384-5973eeb76dfe');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', 'f06ac793-404c-538a-92ab-5a6e75caa445');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '8290783c-f2c2-5001-a922-7992bd01b91c');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '51986105-832b-59c1-9700-72a5e6533a0d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', 'ce6bb183-12d8-51da-a47c-04b4307e87db');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '7cf184fe-01f7-5017-b012-b029d3b2b3a0');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('12c2aaca-0e03-54ab-910a-b4152bb12871', '71091c7e-1fa6-5c1d-b506-0cea733fa10c');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', '3fb2e1a4-93da-5998-beaf-da61ae1b789d');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', 'aa725d90-347e-5c01-b69a-ff960a4a8613');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', '685b870b-11be-5f29-8544-f51010f5aab7');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', '1951cac7-e54d-5fcd-94a1-ac227d81391e');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', '4bbb3dd5-d6c0-54b5-9043-66f061493900');
INSERT INTO role_permissions(role_id, permission_id) VALUES ('a5d82839-50b2-5d91-8bff-df09cb05fe8a', '829f6778-6db2-5d52-bf16-02b83d0f015d');
