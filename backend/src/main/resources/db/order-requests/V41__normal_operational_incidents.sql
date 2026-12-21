CREATE TABLE mvp_order_incidents (
 id UUID PRIMARY KEY,store_id UUID NOT NULL REFERENCES mvp_store_settings(store_id),order_id UUID NOT NULL REFERENCES mvp_orders(id),
 actor_id UUID NOT NULL REFERENCES users(id),order_version BIGINT NOT NULL,reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 240),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER mvp_incident_immutable BEFORE UPDATE OR DELETE ON mvp_order_incidents FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE TRIGGER mvp_incident_no_truncate BEFORE TRUNCATE ON mvp_order_incidents FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();
CREATE INDEX mvp_incidents_order ON mvp_order_incidents(store_id,order_id,created_at);
CREATE INDEX mvp_requests_declined_time ON order_requests(store_id,declined_at) WHERE declined_at IS NOT NULL;
CREATE INDEX mvp_pending_request_queue ON order_requests(store_id,created_at,id) WHERE state='UNADMITTED';
CREATE FUNCTION mvp_incident_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM mvp_orders o WHERE o.id=NEW.order_id AND o.store_id=NEW.store_id)
 OR NOT EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=NEW.id AND c.actor_id=NEW.actor_id AND c.operation='ESCALATE')
 OR NOT EXISTS(SELECT 1 FROM audit_events e WHERE e.action='MVP_ORDER_ESCALATED' AND e.resource_type='MVP_ORDER' AND e.resource_ref=NEW.order_id::text AND e.actor_ref=NEW.actor_id::text AND e.reason=NEW.reason AND e.outcome='SUCCESS')
 THEN RAISE EXCEPTION 'Incident order/receipt/audit required' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_incident_complete AFTER INSERT ON mvp_order_incidents DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_incident_complete();
