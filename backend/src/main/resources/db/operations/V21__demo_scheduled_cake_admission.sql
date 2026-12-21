-- Optional approved DEMO_P03_1. No source/people/authority or activation seeded.
CREATE TABLE scheduled_cake_scopes (
 id UUID PRIMARY KEY,scope_id UUID NOT NULL REFERENCES checkout_scopes(id) ON DELETE RESTRICT,
 contract TEXT NOT NULL CHECK(contract='DEMO_P03_1'),approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),valid_until TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at)),UNIQUE(id,scope_id)
);
CREATE UNIQUE INDEX scheduled_cake_one_live_scope ON scheduled_cake_scopes(scope_id) WHERE revoked_at IS NULL;
CREATE TABLE scheduled_cake_plans (
 plan_id UUID PRIMARY KEY,scope_id UUID NOT NULL,enrollment_id UUID NOT NULL,
 FOREIGN KEY(plan_id,scope_id) REFERENCES checkout_plan_versions(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(enrollment_id,scope_id) REFERENCES scheduled_cake_scopes(id,scope_id) ON DELETE RESTRICT,UNIQUE(plan_id,scope_id)
);
CREATE TABLE scheduled_cake_orders (
 order_id UUID PRIMARY KEY,scope_id UUID NOT NULL,plan_id UUID NOT NULL,payment_deadline TIMESTAMPTZ NOT NULL,first_work_at TIMESTAMPTZ NOT NULL,
 CHECK(isfinite(payment_deadline) AND isfinite(first_work_at) AND first_work_at>=payment_deadline),
 FOREIGN KEY(order_id,scope_id) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(plan_id,scope_id) REFERENCES scheduled_cake_plans(plan_id,scope_id) ON DELETE RESTRICT
);
CREATE FUNCTION scheduled_cake_scope_revoke() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF TG_OP<>'UPDATE' OR OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR (to_jsonb(NEW)-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'revoked_at') THEN RAISE EXCEPTION 'Cake enrollment retained; revoke once' USING ERRCODE='23514';END IF;RETURN NEW;END;$$;
CREATE TRIGGER scheduled_cake_scope_revoke BEFORE UPDATE OR DELETE ON scheduled_cake_scopes FOR EACH ROW EXECUTE FUNCTION scheduled_cake_scope_revoke();
CREATE TRIGGER scheduled_cake_scope_no_truncate BEFORE TRUNCATE ON scheduled_cake_scopes FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable();
CREATE FUNCTION scheduled_cake_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE o checkout_orders;c scheduled_cake_orders;published checkout_plan_versions;e scheduled_cake_scopes;
BEGIN
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target;
 IF NOT EXISTS(SELECT 1 FROM checkout_order_items WHERE order_id=target AND snapshot->>'type'='SCHEDULED_CUSTOM_CAKE') THEN
  IF EXISTS(SELECT 1 FROM scheduled_cake_orders WHERE order_id=target) THEN RAISE EXCEPTION 'Cake policy cannot label an unrelated order' USING ERRCODE='23514';END IF;RETURN;END IF;
 SELECT * INTO STRICT c FROM scheduled_cake_orders WHERE order_id=target AND scope_id=o.scope_id AND plan_id=o.plan_id;
 SELECT * INTO STRICT published FROM checkout_plan_versions WHERE id=o.plan_id;
 SELECT scope.* INTO STRICT e FROM scheduled_cake_scopes scope JOIN scheduled_cake_plans p ON p.enrollment_id=scope.id AND p.scope_id=scope.scope_id WHERE p.plan_id=o.plan_id;
 IF e.contract<>'DEMO_P03_1' OR e.valid_until<o.window_until OR e.created_at>o.created_at OR e.valid_until<=o.created_at OR (e.revoked_at IS NOT NULL AND e.revoked_at<=o.created_at) OR c.payment_deadline<>o.expires_at OR o.window_from<c.payment_deadline+interval '24 hours' OR c.first_work_at IS DISTINCT FROM (SELECT min((w->>'start')::TIMESTAMPTZ) FROM jsonb_array_elements(o.consent_snapshot->'work') w) OR c.first_work_at<c.payment_deadline OR o.consent_snapshot->'scheduledCake'->>'contract' IS DISTINCT FROM 'DEMO_P03_1' OR (o.consent_snapshot->'scheduledCake'->>'paymentDeadline')::TIMESTAMPTZ IS DISTINCT FROM c.payment_deadline OR (o.consent_snapshot->'scheduledCake'->>'firstWorkAt')::TIMESTAMPTZ IS DISTINCT FROM c.first_work_at THEN RAISE EXCEPTION 'Cake admission policy/source/clock incomplete' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM checkout_order_items i WHERE i.order_id=target AND i.snapshot->>'type'='SCHEDULED_CUSTOM_CAKE' AND (i.recipe_version_id IS NULL OR i.recipe_version_id IS DISTINCT FROM (i.snapshot->>'recipeVersionId')::UUID)) THEN RAISE EXCEPTION 'Cake recipe snapshot missing' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM settlement_applications a WHERE a.order_id=target AND (a.applied_at>=c.payment_deadline OR a.applied_at+interval '24 hours'>o.window_from OR NOT EXISTS(SELECT 1 FROM payment_source_keys key WHERE key.id=a.source_key AND key.scope_id=a.scope_id AND key.valid_until>=o.window_until))) THEN RAISE EXCEPTION 'Cake valid-payment minimum notice violated' USING ERRCODE='23514';END IF;
END;$$;
CREATE FUNCTION scheduled_cake_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID;plan checkout_plan_versions;e scheduled_cake_scopes;
BEGIN
 IF TG_TABLE_NAME='scheduled_cake_plans' THEN
  SELECT * INTO STRICT plan FROM checkout_plan_versions WHERE id=NEW.plan_id AND scope_id=NEW.scope_id;
  SELECT * INTO STRICT e FROM scheduled_cake_scopes WHERE id=NEW.enrollment_id AND scope_id=NEW.scope_id;
  IF e.valid_until<(plan.payload->>'validUntil')::TIMESTAMPTZ OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(plan.payload->'plans') p WHERE p->>'kind'='SCHEDULED_CUSTOM_CAKE') OR plan.payload->'policy'->'p03' IS DISTINCT FROM 'null'::JSONB OR NOT EXISTS(SELECT 1 FROM checkout_effects effect WHERE effect.id=plan.effect_id AND effect.completed_at>=e.created_at AND effect.completed_at<e.valid_until AND (e.revoked_at IS NULL OR effect.completed_at<e.revoked_at)) THEN RAISE EXCEPTION 'Cake plan approval/policy missing' USING ERRCODE='23514';END IF;RETURN NEW;
 END IF;
 target=NEW.order_id;PERFORM scheduled_cake_validate_order(target);RETURN NEW;
END;$$;
CREATE CONSTRAINT TRIGGER scheduled_cake_plan_complete AFTER INSERT ON scheduled_cake_plans DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_complete();
CREATE CONSTRAINT TRIGGER scheduled_cake_order_complete AFTER INSERT ON scheduled_cake_orders DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_complete();
CREATE CONSTRAINT TRIGGER scheduled_cake_item_complete AFTER INSERT ON checkout_order_items DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_complete();
CREATE CONSTRAINT TRIGGER scheduled_cake_payment_complete AFTER INSERT ON settlement_applications DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_complete();
DO $$ DECLARE t TEXT;BEGIN FOREACH t IN ARRAY ARRAY['scheduled_cake_plans','scheduled_cake_orders'] LOOP
 EXECUTE format('CREATE TRIGGER scheduled_cake_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
 EXECUTE format('CREATE TRIGGER scheduled_cake_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
END LOOP;END;$$;
CREATE FUNCTION scheduled_cake_validate_decision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c scheduled_cake_orders;e operation_events;
BEGIN
 SELECT * INTO c FROM scheduled_cake_orders WHERE order_id=NEW.order_id;IF NOT FOUND OR NEW.state<>'ACCEPTED' THEN RETURN NEW;END IF;
 SELECT * INTO STRICT e FROM operation_events WHERE order_id=NEW.order_id AND target_id=NEW.order_id AND operation='ACCEPT';
 IF e.at>=c.first_work_at THEN RAISE EXCEPTION 'Cake review missed first work cutoff; retain for resolution' USING ERRCODE='23514';END IF;
 PERFORM scheduled_cake_validate_order(NEW.order_id);RETURN NEW;
END;$$;
CREATE CONSTRAINT TRIGGER scheduled_cake_decision_complete AFTER INSERT ON operation_orders DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION scheduled_cake_validate_decision();
