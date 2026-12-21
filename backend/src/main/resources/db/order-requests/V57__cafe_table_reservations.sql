CREATE TABLE table_booking_settings (
    store_id uuid PRIMARY KEY REFERENCES order_request_single_store(store_id),
    enabled boolean NOT NULL,
    opens_at time NOT NULL,
    closes_at time NOT NULL CHECK (closes_at>opens_at),
    duration_minutes integer NOT NULL CHECK(duration_minutes BETWEEN 30 AND 240 AND duration_minutes%30=0),
    horizon_days integer NOT NULL CHECK(horizon_days BETWEEN 1 AND 30),
    hold_minutes integer NOT NULL CHECK(hold_minutes BETWEEN 2 AND 30),
    version bigint NOT NULL CHECK(version>0)
);
CREATE TABLE cafe_tables (
    id uuid PRIMARY KEY,
    store_id uuid NOT NULL REFERENCES order_request_single_store(store_id),
    label text NOT NULL CHECK(char_length(label) BETWEEN 1 AND 12),
    seats integer NOT NULL CHECK(seats BETWEEN 1 AND 24),
    active boolean NOT NULL,
    version bigint NOT NULL DEFAULT 1 CHECK(version>0),
    UNIQUE(store_id,label),
    UNIQUE(store_id,id)
);
CREATE TABLE table_bookings (
    id uuid PRIMARY KEY,
    store_id uuid NOT NULL,
    table_id uuid NOT NULL,
    customer_id uuid NOT NULL REFERENCES users(id),
    table_label text NOT NULL,
    party_size integer NOT NULL CHECK(party_size BETWEEN 1 AND 24),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK(ends_at>starts_at),
    hold_until timestamptz NOT NULL,
    note text NOT NULL CHECK(char_length(note)<=240),
    state text NOT NULL CHECK(state IN('PENDING','CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','DECLINED','EXPIRED','NO_SHOW')),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(store_id,table_id) REFERENCES cafe_tables(store_id,id),
    CHECK(hold_until<=starts_at)
);
CREATE INDEX table_booking_overlap ON table_bookings(store_id,table_id,starts_at,ends_at)
    WHERE state IN('PENDING','CONFIRMED','CHECKED_IN');
CREATE INDEX table_booking_schedule ON table_bookings(store_id,starts_at);
CREATE INDEX table_booking_customer ON table_bookings(customer_id,created_at DESC);
CREATE TABLE table_booking_events (
    booking_id uuid NOT NULL REFERENCES table_bookings(id),
    version bigint NOT NULL,
    state text NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(booking_id,version)
);
CREATE TRIGGER table_booking_event_immutable BEFORE UPDATE OR DELETE ON table_booking_events
    FOR EACH ROW EXECUTE FUNCTION order_request_immutable();

CREATE FUNCTION record_table_booking_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' THEN
        IF ROW(NEW.id,NEW.store_id,NEW.table_id,NEW.customer_id,NEW.table_label,NEW.party_size,
               NEW.starts_at,NEW.ends_at,NEW.hold_until,NEW.note,NEW.created_at)
            IS DISTINCT FROM ROW(OLD.id,OLD.store_id,OLD.table_id,OLD.customer_id,OLD.table_label,OLD.party_size,
               OLD.starts_at,OLD.ends_at,OLD.hold_until,OLD.note,OLD.created_at)
            OR NEW.version<>OLD.version+1
            OR NOT ((OLD.state='PENDING' AND NEW.state IN('CONFIRMED','CANCELLED','DECLINED','EXPIRED'))
                 OR (OLD.state='CONFIRMED' AND NEW.state IN('CHECKED_IN','CANCELLED','DECLINED','NO_SHOW'))
                 OR (OLD.state='CHECKED_IN' AND NEW.state='COMPLETED'))
        THEN RAISE EXCEPTION 'Invalid table booking transition' USING ERRCODE='23514'; END IF;
    ELSIF NEW.state<>'PENDING' OR NEW.version<>0 THEN
        RAISE EXCEPTION 'Table booking must start pending' USING ERRCODE='23514';
    END IF;
    INSERT INTO table_booking_events(booking_id,version,state) VALUES(NEW.id,NEW.version,NEW.state);
    INSERT INTO customer_journey_notifications(customer_id,source,aggregate_id,version,event)
       VALUES(NEW.customer_id,'table_bookings',NEW.id,NEW.version,'BOOKING_'||NEW.state);
    RETURN NEW;
END $$;
CREATE TRIGGER table_booking_transition AFTER INSERT OR UPDATE ON table_bookings
    FOR EACH ROW EXECUTE FUNCTION record_table_booking_transition();
CREATE TRIGGER table_booking_no_delete BEFORE DELETE ON table_bookings
    FOR EACH ROW EXECUTE FUNCTION order_request_immutable();
