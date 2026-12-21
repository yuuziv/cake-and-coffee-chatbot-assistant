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
 'protocol',CASE WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='25') THEN 'INVENTORY_SOURCE_TRUST_FOUNDATION_V25'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='24') THEN 'INVENTORY_SOURCE_ISSUER_FOUNDATION_V24'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='23') THEN 'C1_DEMO_OWN_UNPAID_CANCELLATION_V23'
 WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='22') THEN 'C1_DEMO_SCHEDULED_CAKE_WORK_V22'
  WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='21') THEN 'C1_DEMO_SCHEDULED_CAKE_ADMISSION_V21' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='20') THEN 'C1_DEMO_OWNER_REPORTS_V20' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='19') THEN 'C1_DEMO_DELIVERY_OUTCOMES_V19' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='18') THEN 'C1_DEMO_DELIVERY_DISPATCH_V18' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='17') THEN 'C1_DEMO_DELIVERY_ADMISSION_V17' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='16') THEN 'C1_DEMO_VERIFIED_PICKUP_V16' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='15') THEN 'C1_DEMO_MATERIAL_WORK_V15' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='14') THEN 'C1_DEMO_ASSIGNED_WORK_V14' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='13') THEN 'C1_DEMO_OPERATIONS_V13' WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='12') THEN 'SYNTHETIC_NO_EXECUTION_V12_SIM_REFUNDS_1' ELSE 'SYNTHETIC_NO_EXECUTION_V11_EXACT_1' END,
 'pgMajor',current_setting('server_version_num')::int/10000,
 'objects', (SELECT count(*) FROM normalized),
 'catalogSha256', (SELECT encode(sha256(convert_to(string_agg(value,E'\n' ORDER BY value COLLATE "C"),'UTF8')),'hex') FROM normalized),
 'migrations',(SELECT jsonb_agg(jsonb_build_array(installed_rank,version,type,script,checksum,success) ORDER BY installed_rank) FROM flyway_schema_history
 WHERE NOT (installed_rank=0 AND version IS NULL AND type='SCHEMA' AND description='<< Flyway Schema Creation >>'
 AND script='"'||current_schema()||'"' AND checksum IS NULL AND success))
)::text
