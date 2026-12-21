-- Cart only. A durable cart is not an inventory or capacity reservation.
CREATE TABLE catalog_consistency_guard (singleton BOOLEAN PRIMARY KEY CHECK (singleton));
INSERT INTO catalog_consistency_guard VALUES (true);

CREATE TABLE carts (
    id UUID PRIMARY KEY,
    user_id UUID REFERENCES users(id) ON DELETE RESTRICT,
    guest_binding UUID UNIQUE,
    state VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE','MERGED','EXPIRED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    CHECK ((user_id IS NULL) <> (guest_binding IS NULL)),
    CHECK (expires_at > created_at)
);
CREATE UNIQUE INDEX uq_cart_active_user ON carts(user_id) WHERE state='ACTIVE' AND user_id IS NOT NULL;
CREATE TABLE cart_items (
    id UUID PRIMARY KEY,
    cart_id UUID NOT NULL REFERENCES carts(id) ON DELETE RESTRICT,
    variant_id UUID NOT NULL REFERENCES product_variants(id) ON DELETE RESTRICT,
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    canonical_selection JSONB NOT NULL CHECK (jsonb_typeof(canonical_selection)='object'),
    canonical_version INTEGER NOT NULL DEFAULT 1 CHECK (canonical_version=1),
    fingerprint VARCHAR(64) NOT NULL CHECK (fingerprint ~ '^[a-f0-9]{64}$'),
    last_snapshot JSONB NOT NULL CHECK (jsonb_typeof(last_snapshot)='object'),
    validated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(cart_id,fingerprint), UNIQUE(id,cart_id)
);
CREATE TABLE cart_merge_intents (
    source_cart_id UUID PRIMARY KEY REFERENCES carts(id) ON DELETE RESTRICT,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    target_cart_id UUID REFERENCES carts(id) ON DELETE RESTRICT,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((consumed_at IS NULL) = (target_cart_id IS NULL)),
    CHECK (source_cart_id IS DISTINCT FROM target_cart_id)
);
CREATE TABLE cart_mutations (
    id UUID PRIMARY KEY,
    owner_scope VARCHAR(40) NOT NULL,
    key_hash VARCHAR(64) NOT NULL CHECK (key_hash ~ '^[a-f0-9]{64}$'),
    request_hash VARCHAR(64) NOT NULL CHECK (request_hash ~ '^[a-f0-9]{64}$'),
    response_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    retain_until TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP + INTERVAL '37 days',
    UNIQUE(owner_scope,key_hash),
    CHECK (retain_until >= created_at + INTERVAL '37 days')
);
CREATE INDEX ix_cart_expiry ON carts(expires_at,id) WHERE state='ACTIVE';
CREATE INDEX ix_cart_intent_user ON cart_merge_intents(user_id) WHERE consumed_at IS NULL;
CREATE INDEX ix_cart_receipt_retention ON cart_mutations(retain_until);
-- Receipts/intents are tombstones: runtime cannot silently rewrite or erase committed effects.
CREATE FUNCTION guard_cart_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND OLD.response_json IS NULL
       AND NEW.response_json IS NOT NULL AND NEW.id=OLD.id
       AND NEW.owner_scope=OLD.owner_scope AND NEW.key_hash=OLD.key_hash
       AND NEW.request_hash=OLD.request_hash AND NEW.created_at=OLD.created_at
       AND NEW.retain_until=OLD.retain_until THEN RETURN NEW; END IF;
    RAISE EXCEPTION 'Cart receipts are immutable' USING ERRCODE='23514';
END; $$;
CREATE TRIGGER cart_receipt_immutable BEFORE UPDATE OR DELETE ON cart_mutations FOR EACH ROW EXECUTE FUNCTION guard_cart_receipt();
CREATE FUNCTION guard_cart_merge_intent() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND OLD.consumed_at IS NULL AND NEW.consumed_at IS NOT NULL
       AND NEW.target_cart_id IS NOT NULL AND NEW.source_cart_id=OLD.source_cart_id
       AND NEW.user_id=OLD.user_id AND NEW.created_at=OLD.created_at THEN RETURN NEW; END IF;
    RAISE EXCEPTION 'Cart merge history is immutable' USING ERRCODE='23514';
END; $$;
CREATE TRIGGER cart_merge_intent_immutable BEFORE UPDATE OR DELETE ON cart_merge_intents FOR EACH ROW EXECUTE FUNCTION guard_cart_merge_intent();
CREATE FUNCTION enforce_cart_limits() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE cart UUID;
BEGIN
    cart := CASE WHEN TG_OP='DELETE' THEN OLD.cart_id ELSE NEW.cart_id END;
    PERFORM 1 FROM carts WHERE id=cart FOR UPDATE;
    IF (SELECT count(*)>20 OR coalesce(sum(quantity),0)>50 FROM cart_items WHERE cart_id=cart) THEN
        RAISE EXCEPTION 'Cart exceeds technical limits' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END; $$;
CREATE CONSTRAINT TRIGGER cart_limits AFTER INSERT OR UPDATE OR DELETE ON cart_items
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_cart_limits();
CREATE FUNCTION require_cart_receipt_result() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS(SELECT 1 FROM cart_mutations WHERE id=NEW.id AND response_json IS NULL) THEN
        RAISE EXCEPTION 'Cart receipt requires a committed result' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END; $$;
CREATE CONSTRAINT TRIGGER cart_receipt_result AFTER INSERT OR UPDATE ON cart_mutations
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION require_cart_receipt_result();
CREATE FUNCTION protect_cart_tombstone_truncate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Cart replay history cannot be truncated' USING ERRCODE='23514'; END; $$;
CREATE TRIGGER cart_receipts_no_truncate BEFORE TRUNCATE ON cart_mutations
    FOR EACH STATEMENT EXECUTE FUNCTION protect_cart_tombstone_truncate();
CREATE TRIGGER cart_intents_no_truncate BEFORE TRUNCATE ON cart_merge_intents
    FOR EACH STATEMENT EXECUTE FUNCTION protect_cart_tombstone_truncate();
