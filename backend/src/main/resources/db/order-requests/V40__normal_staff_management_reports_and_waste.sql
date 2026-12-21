-- Normal single-store operator authority; no roles, permissions, users or capabilities granted.
ALTER TABLE order_request_staff_memberships ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 ADD COLUMN can_manage_staff BOOLEAN NOT NULL DEFAULT false,ADD COLUMN can_read_reports BOOLEAN NOT NULL DEFAULT false,
 ADD COLUMN can_review_exceptions BOOLEAN NOT NULL DEFAULT false,ADD COLUMN can_approve_waste BOOLEAN NOT NULL DEFAULT false;
CREATE FUNCTION mvp_membership_revision() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.version=OLD.version THEN NEW.version=OLD.version+1;
 ELSIF NEW.version<>OLD.version+1 THEN RAISE EXCEPTION 'Membership revision required' USING ERRCODE='23514'; END IF;RETURN NEW;
END $$;
CREATE TRIGGER mvp_membership_revision BEFORE UPDATE ON order_request_staff_memberships FOR EACH ROW EXECUTE FUNCTION mvp_membership_revision();
CREATE TABLE mvp_membership_events (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES order_request_single_store(store_id),user_id UUID NOT NULL REFERENCES users(id),
 actor_id UUID NOT NULL REFERENCES users(id),version BIGINT NOT NULL,active BOOLEAN NOT NULL,capabilities JSONB NOT NULL,
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),UNIQUE(user_id,version)
);
CREATE TABLE mvp_stock_thresholds (
 store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id),ingredient_id UUID NOT NULL REFERENCES ingredients(id),
 unit_id UUID NOT NULL REFERENCES measurement_units(id),minimum_quantity NUMERIC(18,6) NOT NULL CHECK(minimum_quantity>=0),
 operator_reference TEXT NOT NULL CHECK(length(btrim(operator_reference)) BETWEEN 3 AND 240),PRIMARY KEY(store_id,ingredient_id)
);
CREATE TABLE mvp_waste_requests (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id),lot_id UUID NOT NULL REFERENCES inventory_lots(id),
 maker_id UUID NOT NULL REFERENCES users(id),quantity NUMERIC(18,6) NOT NULL CHECK(quantity>0),lot_version BIGINT NOT NULL,
 state TEXT NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','APPROVED')),version BIGINT NOT NULL DEFAULT 0 CHECK(version IN(0,1)),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),evidence_reference TEXT NOT NULL CHECK(length(btrim(evidence_reference)) BETWEEN 3 AND 240),
 approver_id UUID REFERENCES users(id),approved_at TIMESTAMPTZ,document_id UUID UNIQUE REFERENCES mvp_stock_documents(id),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),CHECK(approver_id IS NULL OR approver_id<>maker_id),
 CHECK((state='PENDING' AND version=0 AND approver_id IS NULL AND approved_at IS NULL AND document_id IS NULL)
 OR(state='APPROVED' AND version=1 AND approver_id IS NOT NULL AND approved_at IS NOT NULL AND document_id IS NOT NULL))
);
CREATE FUNCTION mvp_waste_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR OLD.state<>'PENDING' OR NEW.state<>'APPROVED' OR NEW.version<>OLD.version+1
 OR ROW(NEW.id,NEW.store_id,NEW.lot_id,NEW.maker_id,NEW.quantity,NEW.lot_version,NEW.reason,NEW.evidence_reference,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.store_id,OLD.lot_id,OLD.maker_id,OLD.quantity,OLD.lot_version,OLD.reason,OLD.evidence_reference,OLD.created_at)
 THEN RAISE EXCEPTION 'Immutable waste evidence' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER mvp_waste_guard BEFORE UPDATE OR DELETE ON mvp_waste_requests FOR EACH ROW EXECUTE FUNCTION mvp_waste_guard();
CREATE TABLE mvp_exception_reviews (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id),order_id UUID NOT NULL REFERENCES mvp_orders(id),
 actor_id UUID NOT NULL REFERENCES users(id),order_version BIGINT NOT NULL,decision TEXT NOT NULL CHECK(decision IN('ACKNOWLEDGED','FOLLOW_UP_REQUIRED')),
 reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
DO $$ DECLARE t TEXT;BEGIN
 FOREACH t IN ARRAY ARRAY['mvp_membership_events','mvp_exception_reviews'] LOOP
 EXECUTE format('CREATE TRIGGER mvp_history_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION order_request_immutable()',t);
 END LOOP;
 FOREACH t IN ARRAY ARRAY['mvp_membership_events','mvp_exception_reviews','mvp_waste_requests'] LOOP
 EXECUTE format('CREATE TRIGGER mvp_history_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable()',t);
 END LOOP;
END $$;
CREATE INDEX mvp_report_orders_store_created ON mvp_orders(store_id,created_at,id);
CREATE INDEX mvp_report_receipts_time ON mvp_cash_receipts(received_at,order_id);
CREATE INDEX mvp_report_request_store_created ON order_requests(store_id,created_at,id);
CREATE INDEX mvp_report_terminal_events ON mvp_order_events(created_at,order_id,state);
CREATE INDEX mvp_membership_store_page ON order_request_staff_memberships(store_id,user_id);
CREATE UNIQUE INDEX mvp_stock_document_one_movement ON mvp_stock_movements(document_id) WHERE document_id IS NOT NULL;
CREATE FUNCTION mvp_management_evidence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_TABLE_NAME='mvp_membership_events' THEN
  IF NOT EXISTS(SELECT 1 FROM order_request_staff_memberships m WHERE m.user_id=NEW.user_id AND m.store_id=NEW.store_id AND m.version=NEW.version AND m.active=NEW.active)
   OR NOT EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=NEW.user_id AND c.actor_id=NEW.actor_id AND c.operation IN('STAFF_ENROLL','STAFF_UPDATE'))
   OR NOT EXISTS(SELECT 1 FROM audit_events e WHERE e.resource_type='MVP_MEMBERSHIP' AND e.resource_ref=NEW.user_id::text AND e.actor_ref=NEW.actor_id::text AND e.reason=NEW.reason AND e.outcome='SUCCESS')
  THEN RAISE EXCEPTION 'Membership receipt/audit required' USING ERRCODE='23514';END IF;
 ELSIF TG_TABLE_NAME='mvp_exception_reviews' THEN
  IF NOT EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=NEW.id AND c.actor_id=NEW.actor_id AND c.operation='EXCEPTION_REVIEW')
  OR NOT EXISTS(SELECT 1 FROM audit_events e WHERE e.resource_type='MVP_ORDER' AND e.resource_ref=NEW.order_id::text AND e.actor_ref=NEW.actor_id::text AND e.reason=NEW.reason AND e.action='MVP_EXCEPTION_REVIEWED' AND e.outcome='SUCCESS')
  THEN RAISE EXCEPTION 'Review receipt/audit required' USING ERRCODE='23514';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=NEW.id AND c.actor_id=NEW.maker_id AND c.operation='WASTE_REQUEST')
   OR NOT EXISTS(SELECT 1 FROM audit_events e WHERE e.resource_type='MVP_WASTE' AND e.resource_ref=NEW.id::text AND e.actor_ref=NEW.maker_id::text AND e.action='MVP_WASTE_REQUESTED' AND e.outcome='SUCCESS')
  THEN RAISE EXCEPTION 'Waste request provenance required' USING ERRCODE='23514';END IF;
  IF NEW.state='APPROVED' AND (NOT EXISTS(SELECT 1 FROM mvp_stock_documents d JOIN mvp_stock_movements m ON m.document_id=d.id
   WHERE d.id=NEW.document_id AND d.store_id=NEW.store_id AND d.actor_id=NEW.approver_id AND d.kind='COUNT' AND m.lot_id=NEW.lot_id AND m.quantity=-NEW.quantity)
   OR NOT EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=NEW.id AND c.actor_id=NEW.approver_id AND c.operation='WASTE_APPROVE')
   OR NOT EXISTS(SELECT 1 FROM audit_events e WHERE e.resource_type='MVP_WASTE' AND e.resource_ref=NEW.id::text AND e.actor_ref=NEW.approver_id::text AND e.action='MVP_WASTE_APPROVED' AND e.outcome='SUCCESS'))
  THEN RAISE EXCEPTION 'Approved waste requires independent exact ledger/audit/receipt' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER mvp_membership_evidence AFTER INSERT ON mvp_membership_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_management_evidence();
CREATE CONSTRAINT TRIGGER mvp_review_evidence AFTER INSERT ON mvp_exception_reviews DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_management_evidence();
CREATE CONSTRAINT TRIGGER mvp_waste_evidence AFTER INSERT OR UPDATE ON mvp_waste_requests DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_management_evidence();
