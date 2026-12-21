-- Use the effective permission shared by the producer commands and assignment queue.
CREATE OR REPLACE FUNCTION mvp_work_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    current_order mvp_orders;
BEGIN
    SELECT * INTO STRICT current_order FROM mvp_orders WHERE id = NEW.order_id;

    IF NOT EXISTS (
        SELECT 1 FROM order_request_lines line
        WHERE line.request_id = current_order.request_id AND line.request_id = NEW.request_id
          AND line.line_no = NEW.line_no AND line.quantity = NEW.quantity
          AND (line.snapshot #>> '{pricing,recipeVersionId}')::uuid = NEW.recipe_version_id
    ) THEN
        RAISE EXCEPTION 'Work must match immutable request line' USING ERRCODE = '23514';
    END IF;

    IF NOT NEW.completed THEN
        RETURN NEW;
    END IF;

    IF current_order.assigned_to IS DISTINCT FROM NEW.completed_by OR NOT EXISTS (
        SELECT 1 FROM order_request_staff_memberships membership
        JOIN users producer ON producer.id = membership.user_id
        WHERE membership.user_id = NEW.completed_by AND membership.store_id = current_order.store_id
          AND membership.active AND membership.can_prepare AND producer.status = 'ACTIVE'
          AND store_job_permission(membership.user_id, 'PRODUCTION_ASSIGNED_UPDATE')
    ) THEN
        RAISE EXCEPTION 'Line completion requires current assigned producer' USING ERRCODE = 'P4701';
    END IF;

    IF current_order.started_at IS NULL OR NOT EXISTS (
        SELECT 1 FROM audit_events audit
        WHERE audit.resource_type = 'MVP_ORDER' AND audit.resource_ref = current_order.id::text
          AND audit.actor_ref = NEW.completed_by::text AND audit.outcome = 'SUCCESS'
          AND audit.action = 'MVP_LINE_COMPLETED' AND audit.reason = 'line:' || NEW.line_no::text
    ) THEN
        RAISE EXCEPTION 'Line completion requires preparation and audit evidence' USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END
$$;
