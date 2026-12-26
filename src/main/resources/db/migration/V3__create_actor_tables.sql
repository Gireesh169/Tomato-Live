-- Phase 3 (V3): Core actor tables (customers, restaurants, restaurant_operating_hours, riders, rider_availability)

CREATE TABLE customers (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    phone VARCHAR(32),
    default_address_line VARCHAR(255),
    default_city VARCHAR(100),
    default_postal_code VARCHAR(32),
    default_latitude DOUBLE PRECISION,
    default_longitude DOUBLE PRECISION,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_customers_user_id UNIQUE (user_id),
    CONSTRAINT fk_customers_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_customers_default_lat_lng_pair CHECK ((default_latitude IS NULL) = (default_longitude IS NULL)),
    CONSTRAINT chk_customers_default_latitude CHECK (default_latitude IS NULL OR default_latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_customers_default_longitude CHECK (default_longitude IS NULL OR default_longitude BETWEEN -180 AND 180)
);

CREATE UNIQUE INDEX uq_customers_phone
    ON customers (phone)
    WHERE phone IS NOT NULL;

CREATE INDEX idx_customers_default_location
    ON customers (default_latitude, default_longitude)
    WHERE default_latitude IS NOT NULL;

CREATE TABLE restaurants (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL,
    slug VARCHAR(120) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description TEXT,
    phone VARCHAR(32),
    email VARCHAR(255),
    address_line VARCHAR(255) NOT NULL,
    city VARCHAR(100) NOT NULL,
    postal_code VARCHAR(32) NOT NULL,
    country_code CHAR(2) NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    timezone VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    prep_time_minutes SMALLINT NOT NULL DEFAULT 20,
    accepting_orders BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_restaurants_slug UNIQUE (slug),
    CONSTRAINT fk_restaurants_owner_user FOREIGN KEY (owner_user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_restaurants_country_code CHECK (country_code ~ '^[A-Z]{2}$'),
    CONSTRAINT chk_restaurants_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_restaurants_longitude CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT chk_restaurants_status CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'PAUSED', 'SUSPENDED', 'CLOSED')),
    CONSTRAINT chk_restaurants_prep_time CHECK (prep_time_minutes BETWEEN 1 AND 240)
);

CREATE INDEX idx_restaurants_owner_user_id ON restaurants (owner_user_id);
CREATE INDEX idx_restaurants_status_accepting ON restaurants (status, accepting_orders);
CREATE INDEX idx_restaurants_city ON restaurants (city);
CREATE INDEX idx_restaurants_location ON restaurants (latitude, longitude);

CREATE TABLE restaurant_operating_hours (
    id UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL,
    day_of_week SMALLINT NOT NULL,
    open_time TIME NOT NULL,
    close_time TIME NOT NULL,
    is_closed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_restaurant_operating_hours_day UNIQUE (restaurant_id, day_of_week),
    CONSTRAINT fk_restaurant_hours_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id) ON DELETE CASCADE,
    CONSTRAINT chk_restaurant_hours_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_restaurant_hours_window CHECK (is_closed OR open_time < close_time)
);

CREATE TABLE riders (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    phone VARCHAR(32) NOT NULL,
    vehicle_type VARCHAR(32) NOT NULL,
    vehicle_plate VARCHAR(32),
    onboarding_status VARCHAR(32) NOT NULL,
    max_concurrent_orders SMALLINT NOT NULL DEFAULT 1,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_riders_user_id UNIQUE (user_id),
    CONSTRAINT uk_riders_phone UNIQUE (phone),
    CONSTRAINT fk_riders_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_riders_vehicle_type CHECK (vehicle_type IN ('BICYCLE', 'SCOOTER', 'MOTORCYCLE', 'CAR')),
    CONSTRAINT chk_riders_onboarding_status CHECK (onboarding_status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED')),
    CONSTRAINT chk_riders_max_concurrent_orders CHECK (max_concurrent_orders BETWEEN 1 AND 10)
);

CREATE INDEX idx_riders_onboarding_status ON riders (onboarding_status);

CREATE TABLE rider_availability (
    id UUID PRIMARY KEY,
    rider_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    active_order_count SMALLINT NOT NULL DEFAULT 0,
    last_heartbeat_at TIMESTAMPTZ,
    shift_started_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_rider_availability_rider_id UNIQUE (rider_id),
    CONSTRAINT fk_rider_availability_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE CASCADE,
    CONSTRAINT chk_rider_availability_status CHECK (status IN ('OFFLINE', 'ONLINE', 'BUSY', 'ON_BREAK')),
    CONSTRAINT chk_rider_availability_active_count CHECK (active_order_count >= 0)
);

CREATE INDEX idx_rider_availability_dispatch
    ON rider_availability (status, active_order_count, last_heartbeat_at DESC)
    WHERE status = 'ONLINE';

-- Safe rider capacity enforcement at database layer (complements optimistic locking).
CREATE OR REPLACE FUNCTION enforce_rider_capacity()
RETURNS TRIGGER AS $$
DECLARE
    v_max_capacity SMALLINT;
BEGIN
    SELECT max_concurrent_orders
      INTO v_max_capacity
      FROM riders
     WHERE id = NEW.rider_id
       FOR SHARE;

    IF v_max_capacity IS NULL THEN
        RAISE EXCEPTION 'Rider % does not exist', NEW.rider_id
            USING ERRCODE = 'foreign_key_violation';
    END IF;

    IF NEW.active_order_count > v_max_capacity THEN
        RAISE EXCEPTION 'Rider % active_order_count (%) exceeds max_concurrent_orders (%)',
            NEW.rider_id, NEW.active_order_count, v_max_capacity
            USING ERRCODE = 'check_violation';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_rider_capacity
    BEFORE INSERT OR UPDATE OF rider_id, active_order_count ON rider_availability
    FOR EACH ROW
    EXECUTE FUNCTION enforce_rider_capacity();

-- Prevent lowering a rider's max_concurrent_orders below currently active orders.
CREATE OR REPLACE FUNCTION enforce_rider_max_capacity_decrease()
RETURNS TRIGGER AS $$
DECLARE
    v_active_count SMALLINT;
BEGIN
    IF NEW.max_concurrent_orders < OLD.max_concurrent_orders THEN
        SELECT active_order_count
          INTO v_active_count
          FROM rider_availability
         WHERE rider_id = NEW.id
           FOR SHARE;

        IF v_active_count IS NOT NULL AND NEW.max_concurrent_orders < v_active_count THEN
            RAISE EXCEPTION 'Cannot lower max_concurrent_orders (%) below active_order_count (%) for rider %',
                NEW.max_concurrent_orders, v_active_count, NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_rider_max_capacity_decrease
    BEFORE UPDATE OF max_concurrent_orders ON riders
    FOR EACH ROW
    EXECUTE FUNCTION enforce_rider_max_capacity_decrease();
