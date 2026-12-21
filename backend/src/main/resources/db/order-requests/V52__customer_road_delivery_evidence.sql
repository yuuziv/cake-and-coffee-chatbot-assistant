ALTER TABLE customer_addresses
 ADD COLUMN latitude numeric,
 ADD COLUMN longitude numeric,
 ADD COLUMN location_confirmed_at timestamptz,
 ADD COLUMN location_provider text GENERATED ALWAYS AS
  (CASE WHEN location_confirmed_at IS NOT NULL THEN 'GOONG_V2_PLACE_DETAIL' END) STORED,
 ADD CONSTRAINT customer_address_location_complete CHECK (
  num_nonnulls(latitude,longitude,location_confirmed_at)=0 OR
  (num_nonnulls(latitude,longitude,location_confirmed_at)=3 AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)
 );
CREATE TABLE customer_address_location_confirmations (
 customer_id uuid PRIMARY KEY REFERENCES users(id),
 token uuid NOT NULL UNIQUE,
 security_epoch bigint NOT NULL,
 address_fingerprint text NOT NULL,
 latitude numeric NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude numeric NOT NULL CHECK(longitude BETWEEN -180 AND 180),
 expires_at timestamptz NOT NULL
);
CREATE INDEX customer_address_location_confirmation_expiry ON customer_address_location_confirmations(expires_at);
ALTER TABLE customer_checkout_quotes
 ADD COLUMN road_evidence jsonb,
 ADD CONSTRAINT customer_checkout_road_evidence CHECK (
  road_evidence IS NULL OR (fulfillment='DELIVERY' AND jsonb_typeof(road_evidence)='object')
 );
