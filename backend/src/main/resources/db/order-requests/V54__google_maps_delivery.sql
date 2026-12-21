ALTER TABLE customer_addresses
 ADD COLUMN google_place_id text,
 ADD COLUMN google_confirmed_at timestamptz,
 ADD CONSTRAINT customer_google_location_shape CHECK (
  num_nonnulls(google_place_id,google_confirmed_at)=0 OR
  (num_nonnulls(google_place_id,google_confirmed_at)=2 AND length(google_place_id) BETWEEN 1 AND 512 AND google_place_id ~ '^[A-Za-z0-9_-]+$'
   AND location_confirmed_at IS NULL)
 );

ALTER TABLE customer_store_delivery_settings
 ADD COLUMN google_place_id text,
 ADD COLUMN google_confirmed_at timestamptz,
 ADD CONSTRAINT store_google_location_shape CHECK (
  num_nonnulls(google_place_id,google_confirmed_at)=0 OR
  (num_nonnulls(google_place_id,google_confirmed_at)=2 AND length(google_place_id) BETWEEN 1 AND 512 AND google_place_id ~ '^[A-Za-z0-9_-]+$'
   AND location_confirmed_at IS NULL)
 );
DO $$
DECLARE shape text;
BEGIN
 SELECT conname INTO STRICT shape FROM pg_constraint
 WHERE conrelid='customer_store_delivery_settings'::regclass AND contype='c'
 AND pg_get_constraintdef(oid) LIKE '%NOT delivery_enabled%location_confirmed_at IS NOT NULL%';
 EXECUTE format('ALTER TABLE customer_store_delivery_settings DROP CONSTRAINT %I',shape);
END $$;
ALTER TABLE customer_store_delivery_settings ADD CONSTRAINT store_delivery_enabled_shape_v54 CHECK (
 NOT delivery_enabled OR ((cod_enabled OR vnpay_delivery_enabled)
  AND (fee_mode='ZONE_FIXED_V1' OR location_confirmed_at IS NOT NULL OR google_confirmed_at IS NOT NULL))
);

ALTER TABLE customer_address_location_confirmations
 ALTER COLUMN latitude DROP NOT NULL, ALTER COLUMN longitude DROP NOT NULL,
 ADD COLUMN google_place_id text, ADD COLUMN google_store_id uuid REFERENCES order_request_single_store(store_id),
 ADD COLUMN google_settings_version bigint,
 ADD CONSTRAINT customer_location_token_shape_v54 CHECK (
  (num_nonnulls(latitude,longitude)=2 AND num_nonnulls(google_place_id,google_store_id,google_settings_version)=0)
  OR (num_nonnulls(latitude,longitude)=0 AND num_nonnulls(google_place_id,google_store_id,google_settings_version)=3
      AND length(google_place_id) BETWEEN 1 AND 512 AND google_place_id ~ '^[A-Za-z0-9_-]+$' AND google_settings_version>0)
 );
ALTER TABLE store_delivery_location_confirmations
 ALTER COLUMN latitude DROP NOT NULL, ALTER COLUMN longitude DROP NOT NULL, ALTER COLUMN label DROP NOT NULL,
 ADD COLUMN google_place_id text,
 ADD CONSTRAINT store_location_token_shape_v54 CHECK (
  (num_nonnulls(latitude,longitude,label)=3 AND google_place_id IS NULL)
  OR (num_nonnulls(latitude,longitude,label)=0 AND google_place_id IS NOT NULL AND length(google_place_id) BETWEEN 1 AND 512 AND google_place_id ~ '^[A-Za-z0-9_-]+$')
 );

ALTER TABLE customer_checkout_quotes
 ADD COLUMN road_pricing_provider text,
 ADD COLUMN road_pricing_revision text,
 ADD COLUMN road_pricing_policy text;
-- Carry the exact V53 predicate forward for immutable historical rows.
DO $$
DECLARE historical text;
BEGIN
 SELECT pg_get_expr(conbin,conrelid) INTO STRICT historical FROM pg_constraint
 WHERE conrelid='customer_checkout_quotes'::regclass AND conname='checkout_fulfillment_shape_v53';
 ALTER TABLE customer_checkout_quotes DROP CONSTRAINT checkout_fulfillment_shape_v53;
 EXECUTE format($check$
 ALTER TABLE customer_checkout_quotes ADD CONSTRAINT checkout_fulfillment_shape_v54 CHECK (
  (num_nonnulls(road_pricing_provider,road_pricing_revision,road_pricing_policy)=0 AND (%s))
  OR (num_nonnulls(road_pricing_provider,road_pricing_revision,road_pricing_policy)=3
      AND road_pricing_provider='GOOGLE_ROUTES_V2' AND road_pricing_policy='ROAD_DISTANCE_V1'
      AND road_pricing_revision ~ '^[a-f0-9]{64}$'
      AND fulfillment='DELIVERY' AND num_nonnulls(address_id,address_version,address_snapshot)=3
      AND num_nonnulls(zone_id,zone_version,road_evidence)=0 AND delivery_settings_version IS NOT NULL
      AND fee_vnd IN (0,5000,10000,15000))
 )$check$,historical);
END $$;
