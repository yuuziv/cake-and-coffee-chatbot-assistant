CREATE TABLE customer_store_delivery_settings (
 store_id uuid PRIMARY KEY REFERENCES order_request_single_store(store_id),
 province_or_city text NOT NULL CHECK(length(btrim(province_or_city)) BETWEEN 1 AND 120),
 ward_or_commune text NOT NULL CHECK(length(btrim(ward_or_commune)) BETWEEN 1 AND 120),
 district_or_area text NOT NULL CHECK(length(district_or_area)<=120),
 detail_address text NOT NULL CHECK(length(btrim(detail_address)) BETWEEN 1 AND 500),
 handoff_note text NOT NULL CHECK(length(handoff_note)<=500),
 latitude numeric, longitude numeric, location_label text, location_confirmed_at timestamptz,
 delivery_enabled boolean NOT NULL,
 fee_mode text NOT NULL CHECK(fee_mode IN ('ZONE_FIXED_V1','ROAD_DISTANCE_V1')),
 cod_enabled boolean NOT NULL, vnpay_delivery_enabled boolean NOT NULL,
 version bigint NOT NULL CHECK(version>0),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_by uuid NOT NULL REFERENCES users(id),
 CHECK(num_nonnulls(latitude,longitude,location_label,location_confirmed_at)=0 OR
       (num_nonnulls(latitude,longitude,location_label,location_confirmed_at)=4
        AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
        AND length(btrim(location_label)) BETWEEN 1 AND 500)),
 CHECK(NOT delivery_enabled OR
       ((cod_enabled OR vnpay_delivery_enabled) AND (fee_mode='ZONE_FIXED_V1' OR location_confirmed_at IS NOT NULL)))
);
CREATE TABLE store_delivery_location_confirmations (
 store_id uuid PRIMARY KEY REFERENCES order_request_single_store(store_id),
 actor_id uuid NOT NULL REFERENCES users(id),
 security_epoch bigint NOT NULL,
 version bigint NOT NULL CHECK(version>=0),
 token uuid NOT NULL UNIQUE,
 fingerprint text NOT NULL,
 latitude numeric NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude numeric NOT NULL CHECK(longitude BETWEEN -180 AND 180),
 label text NOT NULL CHECK(length(btrim(label)) BETWEEN 1 AND 500),
 expires_at timestamptz NOT NULL
);

-- V36's unnamed fulfillment shape, and only that check. V52 historical road quotes retain their zones.
DO $$
DECLARE shape text;
BEGIN
 SELECT conname INTO STRICT shape FROM pg_constraint
 WHERE conrelid='customer_checkout_quotes'::regclass AND contype='c'
 AND pg_get_constraintdef(oid) LIKE '%zone_id IS NULL%zone_id IS NOT NULL%zone_version IS NOT NULL%';
 EXECUTE format('ALTER TABLE customer_checkout_quotes DROP CONSTRAINT %I',shape);
END $$;
ALTER TABLE customer_checkout_quotes ADD COLUMN delivery_settings_version bigint,
 ADD CONSTRAINT checkout_delivery_settings_version_positive CHECK(delivery_settings_version>0),
 ADD CONSTRAINT checkout_fulfillment_shape_v53 CHECK (
  (fulfillment='PICKUP' AND num_nonnulls(address_id,address_version,address_snapshot,zone_id,zone_version,
     road_evidence,delivery_settings_version)=0 AND fee_vnd=0)
  OR (fulfillment='DELIVERY' AND num_nonnulls(address_id,address_version,address_snapshot)=3 AND (
    (num_nonnulls(zone_id,zone_version)=2 AND (road_evidence IS NULL OR delivery_settings_version IS NULL))
    OR (num_nonnulls(zone_id,zone_version)=0 AND delivery_settings_version IS NOT NULL
        AND road_evidence IS NOT NULL AND (road_evidence @> '{"method":"ROAD_DISTANCE_V1","provider":"GOONG_V2_MATRIX","vehicle":"motorcycle"}')
        AND road_evidence ?& array['origin','destination','revision','measuredAt','distanceMetres','durationSeconds']
        AND jsonb_typeof(road_evidence->'origin')='object' AND jsonb_typeof(road_evidence->'destination')='object'
        AND jsonb_typeof(road_evidence->'revision')='string' AND jsonb_typeof(road_evidence->'measuredAt')='string'
        AND jsonb_typeof(road_evidence->'distanceMetres')='number' AND jsonb_typeof(road_evidence->'durationSeconds')='number')
  ))
 );
