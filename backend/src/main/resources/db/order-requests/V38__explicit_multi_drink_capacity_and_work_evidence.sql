-- Single-drink historical capacity remains valid; multi-drink batches require explicit operator configuration.
ALTER TABLE mvp_store_settings ADD COLUMN max_active_drinks INTEGER CHECK(max_active_drinks BETWEEN 1 AND 10000);
CREATE FUNCTION mvp_work_evidence() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE o mvp_orders; BEGIN
 SELECT * INTO STRICT o FROM mvp_orders WHERE id=NEW.order_id;
 IF NOT EXISTS(SELECT 1 FROM order_request_lines l WHERE l.request_id=o.request_id AND l.request_id=NEW.request_id AND l.line_no=NEW.line_no AND l.quantity=NEW.quantity AND (l.snapshot#>>'{pricing,recipeVersionId}')::uuid=NEW.recipe_version_id)
 THEN RAISE EXCEPTION 'Work must match immutable request line' USING ERRCODE='23514';END IF;
 IF NEW.completed AND (o.started_at IS NULL OR o.assigned_to IS DISTINCT FROM NEW.completed_by
 OR NOT EXISTS(SELECT 1 FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id WHERE m.user_id=NEW.completed_by AND m.store_id=o.store_id AND m.active AND m.can_prepare AND u.status='ACTIVE' AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=m.user_id AND p.code='PRODUCTION_ASSIGNED_UPDATE'))
 OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_type='MVP_ORDER' AND a.resource_ref=o.id::text AND a.actor_ref=NEW.completed_by::text AND a.outcome='SUCCESS' AND a.action='MVP_LINE_COMPLETED' AND a.reason='line:'||NEW.line_no::text))
 THEN RAISE EXCEPTION 'Line completion requires current assigned producer and audit' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_work_evidence AFTER INSERT OR UPDATE ON mvp_order_work DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_work_evidence();
-- Published option material definitions are immutable and must be configured explicitly through Catalog authority.
CREATE TABLE mvp_option_bom_sets (
 recipe_version_id UUID NOT NULL REFERENCES recipe_versions(id),option_value_id UUID NOT NULL REFERENCES option_values(id),
 version BIGINT NOT NULL CHECK(version>=1),active BOOLEAN NOT NULL,line_count INTEGER NOT NULL CHECK(line_count BETWEEN 1 AND 50),
 changed_by UUID NOT NULL REFERENCES users(id),reason TEXT NOT NULL CHECK(length(btrim(reason)) BETWEEN 3 AND 500),
 PRIMARY KEY(recipe_version_id,option_value_id)
);
ALTER TABLE mvp_option_boms ADD FOREIGN KEY(recipe_version_id,option_value_id) REFERENCES mvp_option_bom_sets(recipe_version_id,option_value_id) DEFERRABLE INITIALLY DEFERRED;
CREATE FUNCTION mvp_option_bom_set_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP<>'UPDATE' OR ROW(NEW.recipe_version_id,NEW.option_value_id,NEW.line_count) IS DISTINCT FROM ROW(OLD.recipe_version_id,OLD.option_value_id,OLD.line_count) OR NEW.version<>OLD.version+1
 THEN RAISE EXCEPTION 'Published option BOM identity and definition immutable' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE TRIGGER mvp_option_bom_set_guard BEFORE UPDATE OR DELETE ON mvp_option_bom_sets FOR EACH ROW EXECUTE FUNCTION mvp_option_bom_set_guard();
CREATE TRIGGER mvp_option_bom_immutable BEFORE UPDATE OR DELETE ON mvp_option_boms FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
CREATE FUNCTION mvp_option_bom_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (SELECT count(*) FROM mvp_option_boms b WHERE b.recipe_version_id=NEW.recipe_version_id AND b.option_value_id=NEW.option_value_id)<>NEW.line_count
 OR NOT EXISTS(SELECT 1 FROM audit_events a WHERE a.action='CATALOG_OPTION_BOM_CONFIGURED' AND a.resource_ref=NEW.option_value_id::text AND a.actor_ref=NEW.changed_by::text AND a.outcome='SUCCESS')
 THEN RAISE EXCEPTION 'Complete option BOM and Catalog audit required' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_option_bom_complete AFTER INSERT OR UPDATE ON mvp_option_bom_sets DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_option_bom_complete();
CREATE FUNCTION mvp_option_bom_line_complete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF (SELECT count(*) FROM mvp_option_boms b WHERE b.recipe_version_id=NEW.recipe_version_id AND b.option_value_id=NEW.option_value_id)
 IS DISTINCT FROM (SELECT line_count::bigint FROM mvp_option_bom_sets h WHERE h.recipe_version_id=NEW.recipe_version_id AND h.option_value_id=NEW.option_value_id)
 THEN RAISE EXCEPTION 'Published option material definition cannot be appended' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_option_bom_line_complete AFTER INSERT ON mvp_option_boms DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_option_bom_line_complete();
CREATE FUNCTION customer_request_quote_consistency() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.quote_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM customer_checkout_quotes q WHERE q.id=NEW.quote_id
 AND q.customer_id=NEW.customer_id AND q.store_id=NEW.store_id AND q.cart_id=NEW.cart_id AND q.cart_version=NEW.cart_version
 AND q.fulfillment=NEW.fulfillment AND q.subtotal_vnd=NEW.subtotal_vnd AND q.fee_vnd=NEW.delivery_fee_vnd AND q.total_vnd=NEW.total_vnd
 AND q.address_snapshot IS NOT DISTINCT FROM NEW.delivery_snapshot AND NEW.created_at<=q.expires_at)
 THEN RAISE EXCEPTION 'Owned immutable quote must match request snapshot' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER customer_request_quote_consistency AFTER INSERT ON order_requests DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION customer_request_quote_consistency();
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['customer_addresses','customer_checkout_quotes','customer_delivery_zones','mvp_order_work','mvp_option_bom_sets','mvp_option_boms'] LOOP
 EXECUTE format('CREATE TRIGGER customer_history_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable()',t);
 END LOOP;END $$;
-- Valid Vietnamese mobile and geographic landline numbers; no mandatory legacy district.
ALTER TABLE customer_addresses DROP CONSTRAINT customer_addresses_recipient_phone_check;
ALTER TABLE customer_addresses ADD CONSTRAINT customer_address_vn_phone CHECK(recipient_phone ~ '^(0[35789][0-9]{8}|02[0-9]{9}|[+]84[35789][0-9]{8}|[+]842[0-9]{9})$');
