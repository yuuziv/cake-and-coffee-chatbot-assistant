-- P-E case-only. No PAID/COMMITTED transition, live bank, grants, source, keys or activation seed.
-- V1-V9 functions/constraints/projections remain byte-for-byte unchanged.
CREATE TABLE payment_scopes (
 id UUID PRIMARY KEY, checkout_scope UUID NOT NULL UNIQUE,
 inventory_scope UUID NOT NULL, resource_scope UUID NOT NULL,
 provider_ref UUID NOT NULL, account_ref UUID NOT NULL,
 recipient TEXT NOT NULL CHECK(recipient ~ '^SIMULATED-[a-f0-9-]{36}$'),
 approval_ref UUID NOT NULL, UNIQUE(provider_ref,account_ref), UNIQUE(id,checkout_scope),
 FOREIGN KEY(checkout_scope,inventory_scope) REFERENCES checkout_scopes(id,inventory_scope) ON DELETE RESTRICT,
 FOREIGN KEY(checkout_scope,resource_scope) REFERENCES checkout_scopes(id,resource_scope) ON DELETE RESTRICT
);
CREATE TABLE payment_source_keys (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 key_ref UUID NOT NULL UNIQUE, version INT NOT NULL CHECK(version>0), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(created_at)),
 valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_until)), revoked_at TIMESTAMPTZ,
 CHECK(valid_until>created_at), CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at)),
 UNIQUE(scope_id,version), UNIQUE(id,scope_id)
);
CREATE TABLE payment_grants (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 subject_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 capability TEXT NOT NULL CHECK(capability IN ('INTENT','REVIEW','READ')),
 issued_epoch BIGINT NOT NULL CHECK(issued_epoch>=0), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL,
 revoked_at TIMESTAMPTZ, CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at))
);
CREATE TABLE payment_service_grants (
 service_id UUID NOT NULL, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 capability TEXT NOT NULL CHECK(capability IN ('INTAKE','MATCH')),
 credential_mac TEXT NOT NULL CHECK(credential_mac ~ '^[a-f0-9]{128}$'), approval_ref UUID NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), valid_until TIMESTAMPTZ NOT NULL,
 revoked_at TIMESTAMPTZ, CHECK(isfinite(created_at) AND isfinite(valid_until) AND valid_until>created_at),
 CHECK(revoked_at IS NULL OR (isfinite(revoked_at) AND revoked_at>=created_at)),
 PRIMARY KEY(service_id,scope_id,capability)
);
CREATE TABLE payment_effects (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 kind TEXT NOT NULL CHECK(kind IN ('INTENT_ISSUED','DELIVERY_RECORDED','EVENT_RECONCILED','CASE_REVIEWED','SOURCE_FAULT')),
 actor_ref TEXT NOT NULL CHECK(actor_ref='SYSTEM' OR actor_ref ~ '^[a-f0-9-]{36}$'),
 service_id UUID, service_capability TEXT, target_id UUID NOT NULL,
 completed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(completed_at)),
 CHECK((kind IN ('DELIVERY_RECORDED','EVENT_RECONCILED','SOURCE_FAULT') AND actor_ref='SYSTEM' AND service_id IS NOT NULL AND service_capability=CASE WHEN kind='EVENT_RECONCILED' THEN 'MATCH' ELSE 'INTAKE' END)
    OR (kind IN ('INTENT_ISSUED','CASE_REVIEWED') AND actor_ref<>'SYSTEM' AND service_id IS NULL AND service_capability IS NULL)),
 FOREIGN KEY(service_id,scope_id,service_capability) REFERENCES payment_service_grants(service_id,scope_id,capability) ON DELETE RESTRICT,
 UNIQUE(id,scope_id)
);
CREATE TABLE payment_receipts (
 scope_id UUID NOT NULL, actor_ref TEXT NOT NULL, kind TEXT NOT NULL,
 key_mac TEXT NOT NULL CHECK(key_mac ~ '^[a-f0-9]{128}$'), key_check TEXT NOT NULL CHECK(key_check ~ '^[a-f0-9]{128}$'),
 request_mac TEXT NOT NULL CHECK(request_mac ~ '^[a-f0-9]{128}$'), body_check TEXT NOT NULL CHECK(body_check ~ '^[a-f0-9]{128}$'),
 response JSONB NOT NULL CHECK(jsonb_typeof(response)='object'), effect_id UUID NOT NULL UNIQUE,
 PRIMARY KEY(scope_id,actor_ref,kind,key_mac),
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE payment_intents (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, checkout_scope UUID NOT NULL,
 order_id UUID NOT NULL UNIQUE, owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 order_version BIGINT NOT NULL CHECK(order_version=0), amount_vnd BIGINT NOT NULL CHECK(amount_vnd>0),
 transfer_reference TEXT NOT NULL UNIQUE CHECK(transfer_reference ~ '^PE-[a-f0-9]{128}$'),
 created_at TIMESTAMPTZ NOT NULL CHECK(isfinite(created_at)), expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at) AND expires_at>created_at),
 effect_id UUID NOT NULL UNIQUE,
 FOREIGN KEY(scope_id,checkout_scope) REFERENCES payment_scopes(id,checkout_scope) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,checkout_scope) REFERENCES checkout_orders(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(id,scope_id)
);
-- Identity of a financial transaction is independent of source event ID, revision and signing key.
CREATE TABLE payment_transactions (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 identity_mac TEXT NOT NULL CHECK(identity_mac ~ '^[a-f0-9]{128}$'),
 identity_check TEXT NOT NULL CHECK(identity_check ~ '^[a-f0-9]{128}$'), descriptor TEXT NOT NULL CHECK(descriptor ~ '^[a-f0-9]{128}$'),
 UNIQUE(scope_id,identity_mac), UNIQUE(id,scope_id)
);
CREATE TABLE payment_inbox (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, source_key UUID NOT NULL, transaction_id UUID NOT NULL,
 event_mac TEXT NOT NULL CHECK(event_mac ~ '^[a-f0-9]{128}$'), event_check TEXT NOT NULL CHECK(event_check ~ '^[a-f0-9]{128}$'),
 revision INT NOT NULL CHECK(revision BETWEEN 0 AND 10000), raw_digest TEXT NOT NULL CHECK(raw_digest ~ '^[a-f0-9]{128}$'),
 payload JSONB NOT NULL CHECK(jsonb_typeof(payload)='object'),
 observed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(observed_at)),
 FOREIGN KEY(source_key,scope_id) REFERENCES payment_source_keys(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(transaction_id,scope_id) REFERENCES payment_transactions(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(scope_id,event_mac,revision), UNIQUE(id,scope_id), UNIQUE(id,scope_id,transaction_id)
);
CREATE TABLE payment_deliveries (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, source_key UUID NOT NULL,
 nonce_mac TEXT NOT NULL CHECK(nonce_mac ~ '^[a-f0-9]{128}$'), nonce_check TEXT NOT NULL CHECK(nonce_check ~ '^[a-f0-9]{128}$'),
 envelope_digest TEXT NOT NULL CHECK(envelope_digest ~ '^[a-f0-9]{128}$'), inbox_id UUID NOT NULL,
 outcome TEXT NOT NULL CHECK(outcome IN ('RECORDED','DUPLICATE','TAMPER')),
 effect_id UUID NOT NULL UNIQUE,
 FOREIGN KEY(source_key,scope_id) REFERENCES payment_source_keys(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(inbox_id,scope_id) REFERENCES payment_inbox(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(scope_id,nonce_mac), UNIQUE(id,scope_id)
);
-- These are reported SIMULATED bank observations, UNAPPLIED, not settlement/revenue/refund budget.
CREATE TABLE payment_financial_facts (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, transaction_id UUID NOT NULL, inbox_id UUID NOT NULL,
 kind TEXT NOT NULL CHECK(kind IN ('REPORTED_CREDIT','REVERSAL_NOTICE')),
 amount_text TEXT NOT NULL CHECK(amount_text ~ '^[0-9]{1,30}(\.[0-9]{1,6})?$'),
 currency TEXT NOT NULL CHECK(currency ~ '^[A-Z]{3}$'), amount_vnd BIGINT CHECK(amount_vnd>0),
 effect_id UUID NOT NULL,
 CHECK(amount_vnd IS NULL OR (currency='VND' AND amount_text=amount_vnd::TEXT)),
 FOREIGN KEY(inbox_id,scope_id,transaction_id) REFERENCES payment_inbox(id,scope_id,transaction_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(transaction_id,kind), UNIQUE(id,scope_id)
);
CREATE TABLE payment_cases (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL REFERENCES payment_scopes(id) ON DELETE RESTRICT,
 transaction_id UUID, fault_ref UUID,
 CHECK(num_nonnulls(transaction_id,fault_ref)=1),
 FOREIGN KEY(transaction_id,scope_id) REFERENCES payment_transactions(id,scope_id) ON DELETE RESTRICT,
 UNIQUE(transaction_id), UNIQUE(scope_id,fault_ref), UNIQUE(id,scope_id)
);
CREATE TABLE payment_case_events (
 id UUID PRIMARY KEY, scope_id UUID NOT NULL, case_id UUID NOT NULL, version BIGINT NOT NULL CHECK(version>=0),
 status TEXT NOT NULL CHECK(status IN ('OPEN','ACKNOWLEDGED','ESCALATED')),
 reason TEXT NOT NULL CHECK(reason IN ('SETTLEMENT_BLOCKED','UNDERPAID','OVERPAID','BAD_REFERENCE','WRONG_RECIPIENT','WRONG_CURRENCY','INVALID_AMOUNT','LATE_FUNDS','EXPIRED_ORDER','TIME_UNCERTAIN','SOURCE_UNKNOWN','REVERSAL_REVIEW','DUPLICATE_CONFLICT','TAMPER','PROVIDER_UNAVAILABLE','ACKNOWLEDGED','ESCALATED')),
 intent_id UUID, inbox_id UUID, order_state TEXT, owner_disabled BOOLEAN,
 observed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(observed_at)), effect_id UUID NOT NULL,
 FOREIGN KEY(case_id,scope_id) REFERENCES payment_cases(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(intent_id,scope_id) REFERENCES payment_intents(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(inbox_id,scope_id) REFERENCES payment_inbox(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 UNIQUE(case_id,version), UNIQUE(id,scope_id)
);
CREATE TABLE payment_processing (
 inbox_id UUID PRIMARY KEY, scope_id UUID NOT NULL, case_event UUID NOT NULL UNIQUE, effect_id UUID NOT NULL UNIQUE,
 FOREIGN KEY(inbox_id,scope_id) REFERENCES payment_inbox(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(case_event,scope_id) REFERENCES payment_case_events(id,scope_id) ON DELETE RESTRICT,
 FOREIGN KEY(effect_id,scope_id) REFERENCES payment_effects(id,scope_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION payment_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Payment history immutable' USING ERRCODE='23514'; END; $$;
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['payment_scopes','payment_effects','payment_receipts','payment_intents','payment_transactions','payment_inbox','payment_deliveries','payment_financial_facts','payment_cases','payment_case_events','payment_processing'] LOOP
  EXECUTE format('CREATE TRIGGER payment_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_immutable()',t);
  EXECUTE format('CREATE TRIGGER payment_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
END; $$;
CREATE FUNCTION payment_revoke_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' OR OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR (to_jsonb(NEW)-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'revoked_at') THEN
  RAISE EXCEPTION 'Payment authority revoke only' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
 FOREACH t IN ARRAY ARRAY['payment_grants','payment_source_keys','payment_service_grants'] LOOP
  EXECUTE format('CREATE TRIGGER payment_revoke BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION payment_revoke_only()',t);
  EXECUTE format('CREATE TRIGGER payment_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION payment_immutable()',t);
 END LOOP;
END; $$;
CREATE FUNCTION payment_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e payment_effects; c payment_cases; v BIGINT;
BEGIN
 IF TG_TABLE_NAME='payment_effects' THEN
  SELECT * INTO STRICT e FROM payment_effects WHERE id=NEW.id;
  IF e.completed_at>clock_timestamp() OR
   (SELECT count(*) FROM payment_receipts r WHERE r.effect_id=e.id AND r.scope_id=e.scope_id AND r.actor_ref=e.actor_ref AND r.kind=e.kind)<>1 OR
   (SELECT count(*) FROM audit_events a WHERE a.resource_type='PAYMENT_EFFECT' AND a.resource_ref=e.id::TEXT AND a.action='PE_'||e.kind AND a.actor_ref=e.actor_ref AND a.outcome='SUCCESS')<>1 OR
   NOT (CASE e.kind
    WHEN 'INTENT_ISSUED' THEN EXISTS(SELECT 1 FROM payment_intents i WHERE i.id=e.target_id AND i.effect_id=e.id AND i.owner_id::TEXT=e.actor_ref AND i.scope_id=e.scope_id)
    WHEN 'DELIVERY_RECORDED' THEN EXISTS(SELECT 1 FROM payment_deliveries d WHERE d.id=e.target_id AND d.effect_id=e.id AND d.scope_id=e.scope_id)
    WHEN 'EVENT_RECONCILED' THEN EXISTS(SELECT 1 FROM payment_processing p WHERE p.inbox_id=e.target_id AND p.effect_id=e.id AND p.scope_id=e.scope_id)
    ELSE EXISTS(SELECT 1 FROM payment_case_events x WHERE x.id=e.target_id AND x.effect_id=e.id AND x.scope_id=e.scope_id)
   END) THEN RAISE EXCEPTION 'Incomplete payment effect' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='payment_intents' THEN
  IF NOT EXISTS(SELECT 1 FROM checkout_orders o WHERE o.id=NEW.order_id AND o.owner_id=NEW.owner_id AND o.scope_id=NEW.checkout_scope AND o.amount_vnd=NEW.amount_vnd AND o.expires_at=NEW.expires_at) THEN
   RAISE EXCEPTION 'Payment immutable order mismatch' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='payment_case_events' THEN
  SELECT * INTO STRICT c FROM payment_cases WHERE id=NEW.case_id;
  SELECT max(version) INTO v FROM payment_case_events WHERE case_id=c.id;
  IF (SELECT count(*) FROM payment_case_events WHERE case_id=c.id)<>v+1 OR
   (NEW.inbox_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM payment_inbox i WHERE i.id=NEW.inbox_id AND i.transaction_id=c.transaction_id)) THEN
   RAISE EXCEPTION 'Payment case history gap/source mismatch' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='payment_processing' THEN
  IF NOT EXISTS(SELECT 1 FROM payment_case_events ce JOIN payment_effects fx ON fx.id=ce.effect_id WHERE ce.id=NEW.case_event AND ce.inbox_id=NEW.inbox_id AND ce.effect_id=NEW.effect_id AND fx.kind='EVENT_RECONCILED') THEN
   RAISE EXCEPTION 'Payment processing source mismatch' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;
CREATE CONSTRAINT TRIGGER payment_complete AFTER INSERT ON payment_effects DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION payment_complete();
CREATE CONSTRAINT TRIGGER payment_intent_complete AFTER INSERT ON payment_intents DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION payment_complete();
CREATE CONSTRAINT TRIGGER payment_case_complete AFTER INSERT ON payment_case_events DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION payment_complete();
CREATE CONSTRAINT TRIGGER payment_processing_complete AFTER INSERT ON payment_processing DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION payment_complete();
CREATE INDEX ix_payment_pending ON payment_inbox(scope_id,observed_at,id);
CREATE INDEX ix_payment_effects_time ON payment_effects(scope_id,completed_at);
CREATE INDEX ix_payment_case_latest ON payment_case_events(case_id,version DESC);
