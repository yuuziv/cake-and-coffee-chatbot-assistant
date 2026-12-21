-- Q-E internal only. No permissions, grants, sources, policies, keys or activation seed.
-- This sidecar supplies the finite reviewed metadata absent from V5; no live writer is provided.
CREATE TABLE delivery_quote_assurance (
    publication_id UUID PRIMARY KEY,
    scope_id UUID NOT NULL,
    scope_version BIGINT NOT NULL,
    model_ref UUID NOT NULL,
    solver_bound_ref UUID NOT NULL,
    model_bound_ref UUID NOT NULL,
    datum_bound_ref UUID NOT NULL,
    solver_metres NUMERIC NOT NULL CHECK(solver_metres>=0 AND solver_metres<=1000000 AND scale(solver_metres)<=80),
    model_metres NUMERIC NOT NULL CHECK(model_metres>=0 AND model_metres<=1000000 AND scale(model_metres)<=80),
    datum_metres NUMERIC NOT NULL CHECK(datum_metres>=0 AND datum_metres<=1000000 AND scale(datum_metres)<=80),
    valid_from TIMESTAMPTZ NOT NULL CHECK(isfinite(valid_from)),
    model_valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(model_valid_until) AND model_valid_until>valid_from),
    policy_valid_until TIMESTAMPTZ NOT NULL CHECK(isfinite(policy_valid_until) AND policy_valid_until>valid_from),
    FOREIGN KEY(publication_id,scope_id,scope_version) REFERENCES delivery_policy_publications(id,scope_id,scope_version) ON DELETE RESTRICT,
    UNIQUE(publication_id,scope_id)
);
ALTER TABLE delivery_location_consents ADD CONSTRAINT uq_delivery_consent_quote_binding
    UNIQUE(id,owner_id,location_id,revision_id,review_id);

-- Restricted location-derived numerical metadata. Raw coordinates/address are never copied from V5.
CREATE TABLE delivery_quote_contexts (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scope_id UUID NOT NULL,
    publication_id UUID NOT NULL,
    publication_version BIGINT NOT NULL,
    shop_id UUID NOT NULL,
    shop_revision_id UUID NOT NULL,
    shop_review_id UUID NOT NULL,
    destination_id UUID NOT NULL,
    destination_revision_id UUID NOT NULL,
    destination_review_id UUID NOT NULL,
    consent_id UUID NOT NULL,
    expected_destination_version BIGINT NOT NULL CHECK(expected_destination_version>=0),
    binding_mac CHAR(128) NOT NULL CHECK(binding_mac ~ '^[0-9a-f]{128}$'),
    centre_metres NUMERIC NOT NULL CHECK(centre_metres>=0 AND centre_metres<=21000000 AND scale(centre_metres)<=80),
    lower_metres NUMERIC NOT NULL CHECK(lower_metres>=0),
    upper_metres NUMERIC NOT NULL CHECK(upper_metres<=30000000),
    solver_metres NUMERIC NOT NULL CHECK(solver_metres>=0),
    model_metres NUMERIC NOT NULL CHECK(model_metres>=0),
    datum_metres NUMERIC NOT NULL CHECK(datum_metres>=0),
    shop_representation_metres NUMERIC NOT NULL CHECK(shop_representation_metres>=0),
    destination_representation_metres NUMERIC NOT NULL CHECK(destination_representation_metres>=0),
    shop_pin_metres NUMERIC NOT NULL CHECK(shop_pin_metres>=0),
    destination_pin_metres NUMERIC NOT NULL CHECK(destination_pin_metres>=0),
    created_at TIMESTAMPTZ NOT NULL CHECK(isfinite(created_at)),
    validity_cap TIMESTAMPTZ NOT NULL CHECK(isfinite(validity_cap) AND validity_cap>created_at),
    CHECK(lower_metres<=centre_metres AND centre_metres<=upper_metres),
    CHECK(upper_metres=centre_metres+solver_metres+model_metres+datum_metres+shop_representation_metres+destination_representation_metres+shop_pin_metres+destination_pin_metres),
    CHECK(lower_metres=greatest(0,centre_metres-solver_metres-model_metres-datum_metres-shop_representation_metres-destination_representation_metres-shop_pin_metres-destination_pin_metres)),
    FOREIGN KEY(publication_id,scope_id,publication_version) REFERENCES delivery_policy_publications(id,scope_id,scope_version) ON DELETE RESTRICT,
    FOREIGN KEY(publication_id,scope_id) REFERENCES delivery_quote_assurance(publication_id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(shop_id,scope_id) REFERENCES delivery_locations(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(shop_review_id,shop_revision_id,shop_id) REFERENCES delivery_location_reviews(id,revision_id,location_id) ON DELETE RESTRICT,
    FOREIGN KEY(destination_id,scope_id) REFERENCES delivery_locations(id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(destination_id,owner_id) REFERENCES delivery_locations(id,owner_id) ON DELETE RESTRICT,
    FOREIGN KEY(consent_id,owner_id,destination_id,destination_revision_id,destination_review_id)
      REFERENCES delivery_location_consents(id,owner_id,location_id,revision_id,review_id) ON DELETE RESTRICT,
    UNIQUE(id,owner_id,scope_id)
);
CREATE TABLE delivery_quotes (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    scope_id UUID NOT NULL,
    fee_vnd BIGINT NOT NULL CHECK(fee_vnd IN (0,5000,10000,15000)),
    expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at)),
    FOREIGN KEY(id,owner_id,scope_id) REFERENCES delivery_quote_contexts(id,owner_id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,owner_id,scope_id)
);
CREATE TABLE delivery_quote_assessments (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    scope_id UUID NOT NULL,
    outcome VARCHAR(24) NOT NULL CHECK(outcome IN ('INDETERMINATE','OUT_OF_RANGE')),
    FOREIGN KEY(id,owner_id,scope_id) REFERENCES delivery_quote_contexts(id,owner_id,scope_id) ON DELETE RESTRICT,
    UNIQUE(id,owner_id,scope_id)
);
CREATE TABLE delivery_quote_receipts (
    actor_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    operation VARCHAR(32) NOT NULL CHECK(operation='CREATE_QUOTE_V1'),
    scope_id UUID NOT NULL REFERENCES delivery_authority_scopes(id) ON DELETE RESTRICT,
    key_mac CHAR(128) NOT NULL CHECK(key_mac ~ '^[0-9a-f]{128}$'),
    key_version SMALLINT NOT NULL CHECK(key_version=1),
    canonical_version SMALLINT NOT NULL CHECK(canonical_version=1),
    request_mac CHAR(128) NOT NULL CHECK(request_mac ~ '^[0-9a-f]{128}$'),
    body_mac CHAR(128) NOT NULL CHECK(body_mac ~ '^[0-9a-f]{128}$'),
    kind VARCHAR(16) NOT NULL CHECK(kind IN ('QUOTE','ASSESSMENT')),
    quote_id UUID,
    assessment_id UUID,
    completed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK((kind='QUOTE' AND quote_id IS NOT NULL AND assessment_id IS NULL) OR
          (kind='ASSESSMENT' AND assessment_id IS NOT NULL AND quote_id IS NULL)),
    FOREIGN KEY(quote_id,actor_id,scope_id) REFERENCES delivery_quotes(id,owner_id,scope_id) ON DELETE RESTRICT,
    FOREIGN KEY(assessment_id,actor_id,scope_id) REFERENCES delivery_quote_assessments(id,owner_id,scope_id) ON DELETE RESTRICT,
    PRIMARY KEY(actor_id,operation,scope_id,key_mac),
    UNIQUE(quote_id), UNIQUE(assessment_id)
);
CREATE INDEX ix_delivery_quote_quota ON delivery_quote_receipts(actor_id,scope_id,completed_at);
CREATE INDEX ix_delivery_quote_owner_read ON delivery_quote_contexts(owner_id,id);

CREATE FUNCTION delivery_quote_validate() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c delivery_quote_contexts; p delivery_policy_publications; expected_fee BIGINT;
BEGIN
    SELECT * INTO STRICT c FROM delivery_quote_contexts WHERE id=NEW.id;
    SELECT * INTO STRICT p FROM delivery_policy_publications WHERE id=c.publication_id;
    IF (c.shop_id,c.shop_revision_id,c.shop_review_id) IS DISTINCT FROM (p.location_id,p.revision_id,p.review_id) THEN
        RAISE EXCEPTION 'Quote publication binding mismatch' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='delivery_quotes' THEN
        IF c.upper_metres>5000 OR
          (CASE WHEN c.lower_metres<=2000 THEN 0 ELSE ceil((c.lower_metres-2000)/1000)*5000 END) <>
          (CASE WHEN c.upper_metres<=2000 THEN 0 ELSE ceil((c.upper_metres-2000)/1000)*5000 END) THEN
            RAISE EXCEPTION 'Quote interval is not determined' USING ERRCODE='23514';
        END IF;
        expected_fee=CASE WHEN c.upper_metres<=2000 THEN 0 ELSE ceil((c.upper_metres-2000)/1000)*5000 END;
        IF NEW.fee_vnd<>expected_fee OR NEW.expires_at<>least(c.created_at+interval '5 minutes',c.validity_cap) THEN
            RAISE EXCEPTION 'Invalid immutable quote fee or expiry' USING ERRCODE='23514';
        END IF;
    ELSE
        IF (NEW.outcome='OUT_OF_RANGE') IS DISTINCT FROM (c.lower_metres>5000) OR
          (NEW.outcome='INDETERMINATE' AND c.upper_metres<=5000 AND
           (CASE WHEN c.lower_metres<=2000 THEN 0 ELSE ceil((c.lower_metres-2000)/1000)*5000 END)=
           (CASE WHEN c.upper_metres<=2000 THEN 0 ELSE ceil((c.upper_metres-2000)/1000)*5000 END)) THEN
            RAISE EXCEPTION 'Invalid typed assessment' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER quote_validate BEFORE INSERT ON delivery_quotes FOR EACH ROW EXECUTE FUNCTION delivery_quote_validate();
CREATE TRIGGER assessment_validate BEFORE INSERT ON delivery_quote_assessments FOR EACH ROW EXECUTE FUNCTION delivery_quote_validate();
CREATE FUNCTION delivery_quote_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; effects INTEGER; receipts INTEGER;
BEGIN
    IF TG_TABLE_NAME='delivery_quote_receipts' THEN target=coalesce(NEW.quote_id,NEW.assessment_id);
    ELSE target=NEW.id; END IF;
    SELECT (SELECT count(*) FROM delivery_quotes WHERE id=target)+(SELECT count(*) FROM delivery_quote_assessments WHERE id=target) INTO effects;
    SELECT count(*) INTO receipts FROM delivery_quote_receipts WHERE quote_id=target OR assessment_id=target;
    IF effects<>1 OR receipts<>1 THEN RAISE EXCEPTION 'Effect requires exactly one typed receipt' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END; $$;
DO $$ DECLARE t TEXT; BEGIN
    FOREACH t IN ARRAY ARRAY['delivery_quote_assurance','delivery_quote_contexts','delivery_quotes','delivery_quote_assessments','delivery_quote_receipts'] LOOP
        EXECUTE format('CREATE TRIGGER immutable_quote BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION delivery_authority_immutable()',t);
        EXECUTE format('CREATE TRIGGER immutable_quote_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION delivery_authority_immutable()',t);
        IF t<>'delivery_quote_assurance' THEN
            EXECUTE format('CREATE CONSTRAINT TRIGGER complete_quote AFTER INSERT ON %I DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION delivery_quote_complete()',t);
        END IF;
    END LOOP;
END; $$;
