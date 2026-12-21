-- Bootstrap one append-only audit event stream for sensitive business actions.
-- Phase 0 does NOT define user/role/order/payment schemas. Actor identity is a
-- durable textual snapshot rather than a FK so history survives account removal.
CREATE TABLE audit_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_ref VARCHAR(128),
    action VARCHAR(120) NOT NULL,
    resource_type VARCHAR(80) NOT NULL,
    resource_ref VARCHAR(128) NOT NULL,
    reason TEXT,
    trace_ref VARCHAR(128),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_audit_action_not_blank CHECK (length(btrim(action)) > 0),
    CONSTRAINT chk_audit_resource_ref_not_blank CHECK (length(btrim(resource_ref)) > 0)
);

CREATE INDEX ix_audit_events_occurred_at ON audit_events (occurred_at DESC);
CREATE INDEX ix_audit_events_resource ON audit_events (resource_type, resource_ref, occurred_at DESC);
