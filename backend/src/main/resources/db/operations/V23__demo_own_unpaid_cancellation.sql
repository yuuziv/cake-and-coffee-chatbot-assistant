-- Owner-approved own unpaid cancellation only; no authority/source/configuration seeded.


DO $predecessor$
DECLARE actual jsonb; expected jsonb := '{"objects":4920,"pgMajor":17,"protocol":"C1_DEMO_SCHEDULED_CAKE_WORK_V22","migrations":[[1,"1","SQL","V1__create_audit_events.sql",-1978509494,true],[2,"2","SQL","V2__identity_and_security_audit.sql",-604551163,true],[3,"3","SQL","V3__catalog_and_recipe_versions.sql",448890168,true],[4,"4","SQL","V4__session_carts.sql",554630179,true],[5,"5","SQL","V5__engineering_delivery_authority.sql",-278122209,true],[6,"6","SQL","V6__engineering_delivery_quotes.sql",-465514007,true],[7,"7","SQL","V7__engineering_inventory_core.sql",1975635919,true],[8,"8","SQL","V8__engineering_resources_and_calendars.sql",397373465,true],[9,"9","SQL","V9__engineering_pickup_admission.sql",-949819044,true],[10,"10","SQL","V10__engineering_payment_intake.sql",-639879251,true],[11,"11","SQL","V11__engineering_synthetic_settlement.sql",-710688227,true],[12,"12","SQL","V12__simulation_refund_core.sql",-711131854,true],[13,"13","SQL","V13__demo_order_decisions.sql",1731779699,true],[14,"14","SQL","V14__demo_assigned_work.sql",523907730,true],[15,"15","SQL","V15__demo_material_qc_readiness.sql",-927049986,true],[16,"16","SQL","V16__demo_verified_pickup.sql",-502902617,true],[17,"17","SQL","V17__demo_delivery_admission.sql",1160664575,true],[18,"18","SQL","V18__demo_delivery_dispatch.sql",635751911,true],[19,"19","SQL","V19__demo_delivery_outcomes.sql",-597909247,true],[20,"20","SQL","V20__demo_owner_reports.sql",47948181,true],[21,"21","SQL","V21__demo_scheduled_cake_admission.sql",1921106529,true],[22,"22","SQL","V22__demo_scheduled_cake_work.sql",2145465735,true]],"catalogSha256":["ad8148778081a3daab5f82ff1d186a1521f95963fd3f706223ca44d388d18688","7a670729e53d57190849d714f72b2c43b7f25f0ed413f2148308f4cd29cc2b24"]}'::jsonb;
BEGIN
 SELECT value::jsonb INTO actual FROM (
-- Read-only PG17 catalog contract. Names are normalized for owned test schemas.
WITH objects AS (
 SELECT jsonb_build_array('table', c.relname,c.relkind,c.relrowsecurity,c.relforcerowsecurity)::text AS value
 FROM pg_class c WHERE c.relnamespace=current_schema()::regnamespace AND c.relkind IN ('r','p','v','m','S') AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('column',c.relname,a.attname,a.attnum,format_type(a.atttypid,a.atttypmod),a.attnotnull,a.attidentity,a.attgenerated,pg_get_expr(d.adbin,d.adrelid))::text
 FROM pg_class c JOIN pg_attribute a ON a.attrelid=c.oid LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
 WHERE c.relnamespace=current_schema()::regnamespace AND c.relkind IN ('r','p') AND c.relname<>'flyway_schema_history' AND a.attnum>0 AND NOT a.attisdropped
 UNION ALL
 SELECT jsonb_build_array('constraint',c.relname,k.conname,k.contype,k.convalidated,k.condeferrable,k.condeferred,pg_get_constraintdef(k.oid))::text
 FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid WHERE c.relnamespace=current_schema()::regnamespace AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('trigger',c.relname,t.tgname,t.tgenabled,pg_get_triggerdef(t.oid))::text
 FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid WHERE c.relnamespace=current_schema()::regnamespace AND NOT t.tgisinternal
 UNION ALL
 SELECT jsonb_build_array('internal-trigger',c.relname,k.conname,t.tgtype,t.tgenabled,p.proname,t.tgdeferrable,t.tginitdeferred)::text
 FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_constraint k ON k.oid=t.tgconstraint JOIN pg_proc p ON p.oid=t.tgfoid
 WHERE c.relnamespace=current_schema()::regnamespace AND t.tgisinternal AND c.relname<>'flyway_schema_history'
 UNION ALL
 SELECT jsonb_build_array('function',p.proname,pg_get_function_identity_arguments(p.oid),pg_get_functiondef(p.oid))::text
 FROM pg_proc p WHERE p.pronamespace=current_schema()::regnamespace AND p.prokind='f'
 UNION ALL
 SELECT jsonb_build_array('index',c.relname,i.indisvalid,i.indisready,pg_get_indexdef(i.indexrelid))::text
 FROM pg_index i JOIN pg_class c ON c.oid=i.indrelid WHERE c.relnamespace=current_schema()::regnamespace AND c.relname<>'flyway_schema_history'
), normalized AS (
 SELECT replace(value,current_schema()||'.','@schema@.') AS value FROM objects
)
SELECT jsonb_build_object(
 'protocol',CASE WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='22') THEN 'C1_DEMO_SCHEDULED_CAKE_WORK_V22'
  WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='21') THEN 'C1_DEMO_SCHEDULED_CAKE_ADMISSION_V21' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='20') THEN 'C1_DEMO_OWNER_REPORTS_V20' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='19') THEN 'C1_DEMO_DELIVERY_OUTCOMES_V19' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='18') THEN 'C1_DEMO_DELIVERY_DISPATCH_V18' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='17') THEN 'C1_DEMO_DELIVERY_ADMISSION_V17' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='16') THEN 'C1_DEMO_VERIFIED_PICKUP_V16' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='15') THEN 'C1_DEMO_MATERIAL_WORK_V15' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='14') THEN 'C1_DEMO_ASSIGNED_WORK_V14' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='13') THEN 'C1_DEMO_OPERATIONS_V13' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='12') THEN 'SYNTHETIC_NO_EXECUTION_V12_SIM_REFUNDS_1' ELSE 'SYNTHETIC_NO_EXECUTION_V11_EXACT_1' END,
 'pgMajor',current_setting('server_version_num')::int/10000,
 'objects', (SELECT count(*) FROM normalized),
 'catalogSha256', (SELECT encode(sha256(convert_to(string_agg(value,E'\n' ORDER BY value COLLATE "C"),'UTF8')),'hex') FROM normalized),
 'migrations',(SELECT jsonb_agg(jsonb_build_array(installed_rank,version,type,script,checksum,success) ORDER BY installed_rank) FROM flyway_schema_history
 WHERE NOT (installed_rank=0 AND version IS NULL AND type='SCHEMA' AND description='<< Flyway Schema Creation >>'
 AND script='"'||current_schema()||'"' AND checksum IS NULL AND success))
)::text
 ) AS reviewed(value);
 IF actual->'protocol' IS DISTINCT FROM expected->'protocol' OR actual->'pgMajor' IS DISTINCT FROM expected->'pgMajor'
 OR actual->'objects' IS DISTINCT FROM expected->'objects' OR actual->'migrations' IS DISTINCT FROM expected->'migrations'
 OR NOT (expected->'catalogSha256' @> jsonb_build_array(actual->'catalogSha256')) THEN
 RAISE EXCEPTION 'Own cancellation requires exact reviewed V22 predecessor' USING ERRCODE='23514'; END IF;
END; $predecessor$;


ALTER TABLE checkout_effects DROP CONSTRAINT checkout_effects_actor_kind_check;
ALTER TABLE checkout_effects ADD CONSTRAINT checkout_effects_actor_kind_check CHECK (((((kind)::text = ANY ((ARRAY['ORDER_EXPIRED'::character varying, 'ORDER_SETTLED'::character varying])::text[])) AND ((actor_ref)::text = 'SYSTEM'::text) AND (service_id IS NOT NULL)) OR (((kind)::text = ANY ((ARRAY['PLAN_PUBLISHED'::character varying, 'PLAN_REVOKED'::character varying, 'ORDER_ADMITTED'::character varying, 'ORDER_CANCELLED'::character varying, 'ORDER_DISPOSED'::character varying])::text[])) AND ((actor_ref)::text ~ '^[a-f0-9-]{36}$'::text) AND (service_id IS NULL)) OR (((kind)::text = 'SETTLEMENT_REVIEW'::text) AND ((((actor_ref)::text = 'SYSTEM'::text) AND (service_id IS NOT NULL)) OR (((actor_ref)::text ~ '^[a-f0-9-]{36}$'::text) AND (service_id IS NULL))))));

ALTER TABLE checkout_grants DROP CONSTRAINT checkout_grants_capability_check;
ALTER TABLE checkout_grants ADD CONSTRAINT checkout_grants_capability_check CHECK(capability IN ('PLAN_PUBLISH','ADMIT','CANCEL_OWN'));


ALTER TABLE checkout_effects DROP CONSTRAINT checkout_effects_kind_check;
ALTER TABLE checkout_effects ADD CONSTRAINT checkout_effects_kind_check CHECK(kind IN ('PLAN_PUBLISHED','PLAN_REVOKED','ORDER_ADMITTED','ORDER_EXPIRED','ORDER_SETTLED','ORDER_DISPOSED','SETTLEMENT_REVIEW','ORDER_CANCELLED'));


ALTER TABLE checkout_orders DROP CONSTRAINT checkout_orders_state_version_check;
ALTER TABLE checkout_orders ADD CONSTRAINT checkout_orders_state_version_check CHECK((state='AWAITING_PAYMENT' AND version=0) OR(state IN ('EXPIRED','PAID_PENDING_REVIEW','CANCELLED') AND version=1) OR(state='REJECTED_UNSTARTED' AND version=2));


ALTER TABLE checkout_order_events DROP CONSTRAINT checkout_order_events_state_version_check;
ALTER TABLE checkout_order_events ADD CONSTRAINT checkout_order_events_state_version_check CHECK((state='AWAITING_PAYMENT' AND version=0) OR(state IN ('EXPIRED','PAID_PENDING_REVIEW','CANCELLED') AND version=1) OR(state='REJECTED_UNSTARTED' AND version=2));


ALTER TABLE payment_case_events DROP CONSTRAINT payment_case_events_reason_check;
ALTER TABLE payment_case_events ADD CONSTRAINT payment_case_events_reason_check CHECK ((reason = ANY (ARRAY['SETTLEMENT_BLOCKED'::text, 'UNDERPAID'::text, 'OVERPAID'::text, 'BAD_REFERENCE'::text, 'WRONG_RECIPIENT'::text, 'WRONG_CURRENCY'::text, 'INVALID_AMOUNT'::text, 'LATE_FUNDS'::text, 'EXPIRED_ORDER'::text, 'CANCELLED_ORDER'::text, 'TIME_UNCERTAIN'::text, 'SOURCE_UNKNOWN'::text, 'REVERSAL_REVIEW'::text, 'DUPLICATE_CONFLICT'::text, 'TAMPER'::text, 'PROVIDER_UNAVAILABLE'::text, 'ACKNOWLEDGED'::text, 'ESCALATED'::text])));


ALTER TABLE settlement_commands DROP CONSTRAINT settlement_commands_reason_check;
ALTER TABLE settlement_commands ADD CONSTRAINT settlement_commands_reason_check CHECK ((reason = ANY (ARRAY['SYNTHETIC_PAYMENT_APPLIED'::text, 'FINANCIAL_DISPOSITION_REQUIRED'::text, 'UNDERPAID'::text, 'OVERPAID'::text, 'BAD_REFERENCE'::text, 'WRONG_RECIPIENT'::text, 'WRONG_CURRENCY'::text, 'INVALID_AMOUNT'::text, 'LATE_FUNDS'::text, 'EXPIRED_ORDER'::text, 'CANCELLED_ORDER'::text, 'TIME_UNCERTAIN'::text, 'SOURCE_UNKNOWN'::text, 'REVERSAL_REVIEW'::text, 'DUPLICATE_CONFLICT'::text, 'HISTORICAL_SOURCE'::text, 'UNSAFE_NO_WORK'::text, 'SOURCE_CHANGED'::text])));


CREATE OR REPLACE FUNCTION checkout_root() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Checkout root history retained' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='checkout_orders' THEN
  IF NOT ((OLD.state='AWAITING_PAYMENT' AND NEW.state IN ('EXPIRED','PAID_PENDING_REVIEW','CANCELLED')) OR (OLD.state='PAID_PENDING_REVIEW' AND NEW.state='REJECTED_UNSTARTED')) OR NEW.version<>OLD.version+1 OR
     (to_jsonb(NEW)-ARRAY['state','version']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','version']) THEN
   RAISE EXCEPTION 'Illegal checkout order transition' USING ERRCODE='23514'; END IF;
 ELSE
  IF NEW.revision<>OLD.revision+1 OR (to_jsonb(NEW)-ARRAY['revision','active_plan']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['revision','active_plan']) THEN
   RAISE EXCEPTION 'Checkout scope binding immutable' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END; $$;

CREATE OR REPLACE FUNCTION checkout_validate_order(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE o checkout_orders; lot UUID;
BEGIN
 SELECT * INTO STRICT o FROM checkout_orders WHERE id=target;
 IF o.item_count<>(SELECT count(*) FROM checkout_order_items WHERE order_id=target) OR
 o.amount_vnd<>(SELECT coalesce(sum(line_vnd),0) FROM checkout_order_items WHERE order_id=target)+coalesce((SELECT fee_vnd FROM delivery_admissions WHERE order_id=target),0) OR
 (SELECT coalesce(sum(quantity),0) FROM checkout_order_items WHERE order_id=target)>50 OR
 NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=target AND version=o.version AND state=o.state) OR
 NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=target AND version=0) OR
 o.stock_count<>(SELECT count(*) FROM checkout_stock_allocations WHERE order_id=target) OR
 o.resource_count<>(SELECT count(*) FROM checkout_resource_allocations WHERE order_id=target) THEN
 RAISE EXCEPTION 'Checkout order incomplete' USING ERRCODE='23514'; END IF;
 IF (SELECT count(*) FROM checkout_order_events WHERE order_id=target)<>o.version+1 OR
  (o.state IN ('PAID_PENDING_REVIEW','REJECTED_UNSTARTED') AND NOT EXISTS(SELECT 1 FROM settlement_applications WHERE order_id=target)) OR
  (o.state='REJECTED_UNSTARTED' AND NOT EXISTS(SELECT 1 FROM settlement_liabilities l JOIN settlement_applications a ON a.effect_id=l.application_id WHERE a.order_id=target)) THEN
  RAISE EXCEPTION 'Missing settlement/disposition history' USING ERRCODE='23514'; END IF;
 IF o.state='CANCELLED' AND (EXISTS(SELECT 1 FROM settlement_applications WHERE order_id=target)
 OR EXISTS(SELECT 1 FROM operation_orders WHERE order_id=target)
 OR NOT EXISTS(SELECT 1 FROM checkout_effects e JOIN checkout_order_events ev ON ev.effect_id=e.id AND ev.order_id=target
 WHERE e.target_id=target AND e.scope_id=o.scope_id AND e.kind='ORDER_CANCELLED' AND e.actor_ref=o.owner_id::text
 AND e.service_id IS NULL AND e.result_version=1 AND e.completed_at<o.expires_at AND ev.version=1 AND ev.state='CANCELLED')) THEN
 RAISE EXCEPTION 'Cancelled unpaid order requires original owner/deadline receipt and no paid/work history' USING ERRCODE='23514'; END IF;
 FOR lot IN SELECT DISTINCT lot_id FROM checkout_stock_allocations WHERE order_id=target LOOP
  IF EXISTS(SELECT 1 FROM inventory_balances b WHERE b.lot_id=lot AND (b.committed<>(SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='PAID_PENDING_REVIEW')-(SELECT coalesce(sum(c.quantity),0) FROM operation_consumptions c JOIN checkout_stock_allocations used ON used.id=c.allocation_id WHERE used.lot_id=lot)-(SELECT coalesce(sum(i.quantity),0) FROM fulfillment_issues i JOIN checkout_stock_allocations issued ON issued.id=i.allocation_id WHERE issued.lot_id=lot)-(SELECT coalesce(sum(i.quantity),0) FROM delivery_issues i JOIN checkout_stock_allocations issued ON issued.id=i.allocation_id WHERE issued.lot_id=lot) OR b.held<>
   (SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders r ON r.id=a.order_id WHERE a.lot_id=lot AND r.state='AWAITING_PAYMENT'))) THEN
   RAISE EXCEPTION 'Checkout held projection mismatch or unowned commitment' USING ERRCODE='23514'; END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id WHERE a.order_id=target AND a.unit_id<>l.unit_id) THEN
 RAISE EXCEPTION 'Checkout lot unit mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM checkout_stock_allocations WHERE order_id=target AND (required_until<o.expires_at OR required_until>o.window_until)) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=target AND
  (a.start_at<o.expires_at OR a.end_at>o.window_until OR a.units>r.units)) THEN
 RAISE EXCEPTION 'Checkout allocation outside held planning interval or physical units' USING ERRCODE='23514'; END IF;
END; $$;

CREATE OR REPLACE FUNCTION checkout_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; e checkout_effects; o checkout_orders;
BEGIN
 IF TG_TABLE_NAME='audit_events' THEN target=NEW.resource_ref::UUID;
 ELSIF TG_TABLE_NAME='checkout_effects' THEN target=NEW.id; ELSE target=NEW.effect_id; END IF;
 SELECT * INTO STRICT e FROM checkout_effects WHERE id=target;
 IF e.completed_at>clock_timestamp() THEN RAISE EXCEPTION 'Checkout effect cannot be future dated' USING ERRCODE='23514'; END IF;
 IF (SELECT count(*) FROM checkout_receipts WHERE effect_id=target)<>1 OR
 (SELECT count(*) FROM audit_events WHERE resource_type='CHECKOUT_EFFECT' AND resource_ref=target::TEXT)<>1 OR
 NOT EXISTS(SELECT 1 FROM audit_events WHERE resource_type='CHECKOUT_EFFECT' AND resource_ref=target::TEXT AND outcome='SUCCESS' AND action='C1_'||e.kind AND actor_ref=e.actor_ref) THEN
 RAISE EXCEPTION 'Checkout effect requires one receipt and typed SUCCESS audit' USING ERRCODE='23514'; END IF;
 IF e.kind IN ('ORDER_SETTLED','ORDER_DISPOSED','SETTLEMENT_REVIEW') THEN
  PERFORM settlement_validate_effect(e.id);
  IF e.kind<>'SETTLEMENT_REVIEW' THEN PERFORM checkout_validate_order(e.target_id); END IF;
 ELSIF e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_CANCELLED') THEN
  SELECT * INTO STRICT o FROM checkout_orders WHERE id=e.target_id AND scope_id=e.scope_id;
  IF NOT EXISTS(SELECT 1 FROM checkout_order_events WHERE order_id=o.id AND effect_id=e.id AND version=e.result_version AND version=CASE WHEN e.kind='ORDER_ADMITTED' THEN 0 ELSE 1 END) THEN
   RAISE EXCEPTION 'Checkout event/effect mismatch' USING ERRCODE='23514'; END IF;
  IF (e.kind='ORDER_ADMITTED' AND (e.actor_ref<>o.owner_id::TEXT OR e.completed_at<>o.created_at)) OR
     (e.kind='ORDER_EXPIRED' AND e.completed_at<o.expires_at) OR
     (e.kind='ORDER_CANCELLED' AND (o.state<>'CANCELLED' OR e.actor_ref<>o.owner_id::text OR e.service_id IS NOT NULL OR e.completed_at>=o.expires_at OR e.result_version<>1
      OR NOT EXISTS(SELECT 1 FROM checkout_order_events ev WHERE ev.order_id=o.id AND ev.effect_id=e.id AND ev.version=1 AND ev.state='CANCELLED'))) THEN
   RAISE EXCEPTION 'Checkout effect chronology/owner mismatch' USING ERRCODE='23514'; END IF;
  PERFORM checkout_validate_order(o.id);
 ELSIF e.kind='PLAN_PUBLISHED' AND NOT EXISTS(SELECT 1 FROM checkout_plan_versions WHERE effect_id=e.id AND id=e.target_id AND scope_id=e.scope_id AND revision=e.result_version AND publisher_id::TEXT=e.actor_ref) THEN
  RAISE EXCEPTION 'Checkout publication incomplete' USING ERRCODE='23514';
 ELSIF e.kind='PLAN_REVOKED' AND NOT EXISTS(SELECT 1 FROM checkout_scopes WHERE id=e.target_id AND id=e.scope_id AND revision=e.result_version AND active_plan IS NULL) THEN
  RAISE EXCEPTION 'Checkout revocation incomplete' USING ERRCODE='23514';
 END IF; RETURN NEW;
END; $$;

CREATE OR REPLACE FUNCTION checkout_validate_resource(target UUID) RETURNS void LANGUAGE plpgsql AS $$
DECLARE base checkout_resource_bases; cur UUID; start_time TIMESTAMPTZ; end_time TIMESTAMPTZ; point TIMESTAMPTZ; expected BIGINT; actual BIGINT;
BEGIN
 SELECT * INTO base FROM checkout_resource_bases WHERE resource_id=target;
 IF NOT FOUND THEN RETURN; END IF;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=base.version_id AND resource_id=target AND scope_id=base.resource_scope) THEN
  RAISE EXCEPTION 'Checkout occupancy base binding mismatch' USING ERRCODE='23514'; END IF;
 SELECT version_id INTO STRICT cur FROM resource_occupancy_current WHERE resource_id=target AND scope_id=base.resource_scope;
 IF NOT EXISTS(SELECT 1 FROM checkout_occupancy_publications p JOIN checkout_effects e ON e.id=p.effect_id
   JOIN resource_occupancy_versions v ON v.id=p.version_id
   WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_DISPOSED','ORDER_CANCELLED')
   AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) AND NOT EXISTS(SELECT 1 FROM fulfillment_occupancy_publications p JOIN fulfillment_commands e ON e.id=p.effect_id JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.operation='HANDOVER' AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) AND NOT EXISTS(SELECT 1 FROM delivery_occupancy_publications p JOIN delivery_events e ON e.id=p.effect_id JOIN resource_occupancy_versions v ON v.id=p.version_id WHERE p.version_id=cur AND p.resource_id=target AND e.scope_id=base.scope_id AND e.operation='COLLECT' AND v.resource_id=target AND v.scope_id=base.resource_scope AND v.evidence_ref=e.id) THEN
  RAISE EXCEPTION 'Checkout occupancy provenance mismatch' USING ERRCODE='23514'; END IF;
 SELECT effective_from,effective_until INTO STRICT start_time,end_time FROM resource_occupancy_versions WHERE id=base.version_id;
 IF NOT EXISTS(SELECT 1 FROM resource_occupancy_versions WHERE id=cur AND effective_from=start_time AND effective_until=end_time) OR
 EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND (a.start_at<start_time OR a.end_at>end_time)) THEN
  RAISE EXCEPTION 'Checkout occupancy coverage mismatch' USING ERRCODE='23514'; END IF;
 FOR point IN
  SELECT start_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT end_at FROM resource_occupancy_segments WHERE version_id IN (cur,base.version_id)
  UNION SELECT a.start_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id)
  UNION SELECT a.end_at FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id)
 LOOP
  SELECT coalesce(sum(units),0) INTO expected FROM resource_occupancy_segments WHERE version_id=base.version_id AND start_at<=point AND end_at>point;
  SELECT expected+coalesce(sum(a.units),0) INTO expected FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND a.start_at<=point AND a.end_at>point;
  SELECT coalesce(sum(units),0) INTO actual FROM resource_occupancy_segments WHERE version_id=cur AND start_at<=point AND end_at>point;
  IF actual<>expected THEN RAISE EXCEPTION 'Checkout occupancy projection mismatch' USING ERRCODE='23514'; END IF;
 END LOOP;
 -- A qualification publication cannot silently remove a skill required by an unreleased booking.
 IF EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id
   JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill
   WHERE a.resource_id=target AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) AND NOT EXISTS(
    SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID
     AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at)) THEN
  RAISE EXCEPTION 'Checkout required skill no longer covers booking' USING ERRCODE='23514'; END IF;
END; $$;

CREATE OR REPLACE FUNCTION checkout_occupancy_complete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM checkout_resource_bases b JOIN checkout_effects e ON e.id=NEW.effect_id
  JOIN resource_occupancy_versions v ON v.id=NEW.version_id
  WHERE b.resource_id=NEW.resource_id AND v.resource_id=b.resource_id AND v.scope_id=b.resource_scope AND v.evidence_ref=e.id
   AND e.scope_id=b.scope_id AND e.kind IN ('ORDER_ADMITTED','ORDER_EXPIRED','ORDER_DISPOSED','ORDER_CANCELLED') AND EXISTS(
    SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=e.target_id AND a.resource_id=b.resource_id AND a.scope_id=e.scope_id)) THEN
  RAISE EXCEPTION 'Checkout occupancy publication/effect binding mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
