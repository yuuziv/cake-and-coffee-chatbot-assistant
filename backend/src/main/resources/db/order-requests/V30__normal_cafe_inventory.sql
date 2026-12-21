-- Normal operator-confirmed physical intake; not SourceIssuer attestation or activation of B2 APIs.
ALTER TABLE order_request_staff_memberships
 ADD COLUMN can_stock_read BOOLEAN NOT NULL DEFAULT false, ADD COLUMN can_stock_write BOOLEAN NOT NULL DEFAULT false,
 ADD COLUMN can_accept BOOLEAN NOT NULL DEFAULT false, ADD COLUMN can_cash BOOLEAN NOT NULL DEFAULT false,
 ADD COLUMN can_prepare BOOLEAN NOT NULL DEFAULT false, ADD COLUMN can_manage_queue BOOLEAN NOT NULL DEFAULT false,
 ADD COLUMN can_handover BOOLEAN NOT NULL DEFAULT false;
CREATE TABLE mvp_store_settings (
 store_id UUID PRIMARY KEY REFERENCES order_request_single_store(store_id),
 inventory_scope UUID NOT NULL UNIQUE REFERENCES inventory_scopes(id), location_id UUID NOT NULL,
 max_active_orders INTEGER NOT NULL CHECK(max_active_orders BETWEEN 1 AND 200),
 request_valid_minutes INTEGER NOT NULL CHECK(request_valid_minutes BETWEEN 1 AND 1440),
 cash_enabled BOOLEAN NOT NULL DEFAULT false,
 FOREIGN KEY(location_id,inventory_scope) REFERENCES inventory_locations(id,scope_id)
);
CREATE TABLE mvp_unit_conversions (
 from_unit UUID NOT NULL REFERENCES measurement_units(id), to_unit UUID NOT NULL REFERENCES measurement_units(id),
 factor NUMERIC(30,12) NOT NULL CHECK(factor>0), active BOOLEAN NOT NULL DEFAULT false,
 PRIMARY KEY(from_unit,to_unit), CHECK(from_unit<>to_unit)
);
CREATE TABLE mvp_commands (
 actor_id UUID NOT NULL REFERENCES users(id),store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),
 key_hash TEXT NOT NULL CHECK(key_hash ~ '^[a-f0-9]{64}$'),request_hash TEXT NOT NULL CHECK(request_hash ~ '^[a-f0-9]{64}$'),
 operation TEXT NOT NULL, resource_id UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(actor_id,store_id,key_hash)
);
CREATE TABLE mvp_stock_documents (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id), actor_id UUID NOT NULL REFERENCES users(id),
 kind TEXT NOT NULL CHECK(kind IN ('RECEIVE','COUNT','QC')), reference TEXT NOT NULL CHECK(length(btrim(reference)) BETWEEN 1 AND 160),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 500), lot_id UUID NOT NULL REFERENCES inventory_lots(id) DEFERRABLE INITIALLY DEFERRED,
 ingredient_id UUID NOT NULL REFERENCES ingredients(id), unit_id UUID NOT NULL REFERENCES measurement_units(id),
 entered_unit UUID NOT NULL REFERENCES measurement_units(id),entered_quantity NUMERIC NOT NULL,base_quantity NUMERIC NOT NULL,conversion_factor NUMERIC NOT NULL CHECK(conversion_factor>0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), UNIQUE(store_id,kind,reference)
);
CREATE TABLE mvp_inventory_effects (
 effect_id UUID PRIMARY KEY REFERENCES inventory_effects(id) DEFERRABLE INITIALLY DEFERRED,
 document_id UUID NOT NULL UNIQUE REFERENCES mvp_stock_documents(id)
);
CREATE TABLE mvp_stock_movements (
 id UUID PRIMARY KEY,lot_id UUID NOT NULL REFERENCES inventory_lots(id),
 document_id UUID REFERENCES mvp_stock_documents(id),order_id UUID,
 kind TEXT NOT NULL CHECK(kind IN ('COUNT','CONSUME')), quantity NUMERIC NOT NULL CHECK(quantity<>0 AND scale(quantity)<=6),
 actor_id UUID NOT NULL REFERENCES users(id),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK((kind='COUNT' AND document_id IS NOT NULL AND order_id IS NULL) OR (kind='CONSUME' AND order_id IS NOT NULL AND document_id IS NULL AND quantity<0)),
 UNIQUE(order_id,lot_id)
);
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['mvp_commands','mvp_stock_documents','mvp_inventory_effects','mvp_stock_movements'] LOOP
  EXECUTE format('CREATE TRIGGER mvp_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION inventory_immutable()',t);
  EXECUTE format('CREATE TRIGGER mvp_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION inventory_immutable()',t);
 END LOOP;
END $$;

-- Preserve all legacy ledger/effect rules; add only typed normal provenance.
CREATE OR REPLACE FUNCTION inventory_validate_lot() RETURNS trigger LANGUAGE plpgsql AS $$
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
      OR b.on_hand<>((SELECT coalesce(sum(quantity),0) FROM inventory_movements WHERE lot_id=target)+(SELECT coalesce(sum(quantity),0) FROM mvp_stock_movements WHERE lot_id=target))
      OR (SELECT count(*) FROM inventory_movements WHERE lot_id=target AND kind='CREDIT' AND quantity=s.quantity)<>1 THEN
        RAISE EXCEPTION 'Inventory ledger projection mismatch' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION inventory_complete_effect() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; e inventory_effects;
BEGIN
    IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
    ELSIF TG_TABLE_NAME='inventory_effects' THEN target=NEW.id;
    ELSE target=NEW.effect_id; END IF;
    SELECT * INTO STRICT e FROM inventory_effects WHERE id=target;
    IF EXISTS(SELECT 1 FROM mvp_inventory_effects p WHERE p.effect_id=target) THEN
      IF NOT EXISTS(SELECT 1 FROM mvp_inventory_effects p JOIN mvp_stock_documents d ON d.id=p.document_id
       JOIN mvp_store_settings cfg ON cfg.store_id=d.store_id
       WHERE p.effect_id=target AND d.actor_id=e.actor_id AND cfg.inventory_scope=e.scope_id
       AND ((d.kind='RECEIVE' AND e.kind='RECEIPT_POSTED') OR (d.kind='QC' AND e.kind='QC_REVIEWED'))
       AND EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=d.id AND c.actor_id=d.actor_id AND c.store_id=d.store_id)
       AND EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='MVP_STOCK_DOCUMENT' AND a.resource_ref=d.id::text
         AND a.actor_ref=d.actor_id::text AND a.outcome='SUCCESS' AND a.reason=d.reason)) THEN
        RAISE EXCEPTION 'Normal physical inventory provenance incomplete' USING ERRCODE='23514';
      END IF;
      RETURN NEW;
    END IF;
    IF (SELECT count(*) FROM inventory_command_receipts WHERE effect_id=target)<>1 OR
       (SELECT count(*) FROM audit_events WHERE resource_type='B2_COMMAND_EFFECT' AND resource_ref=target::TEXT)<>1 OR
       NOT EXISTS(SELECT 1 FROM audit_events WHERE resource_type='B2_COMMAND_EFFECT' AND resource_ref=target::TEXT
          AND action='B2_'||e.kind AND outcome='SUCCESS' AND actor_ref=e.actor_id::TEXT) THEN
        RAISE EXCEPTION 'Inventory effect requires one typed receipt and SUCCESS audit' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER mvp_ledger_complete AFTER INSERT ON mvp_stock_movements
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION inventory_validate_lot();

CREATE FUNCTION mvp_settings_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.store_id,NEW.inventory_scope,NEW.location_id) IS DISTINCT FROM ROW(OLD.store_id,OLD.inventory_scope,OLD.location_id) THEN RAISE EXCEPTION 'Normal store inventory identity immutable' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER mvp_settings_guard BEFORE UPDATE OR DELETE ON mvp_store_settings FOR EACH ROW EXECUTE FUNCTION mvp_settings_guard();
