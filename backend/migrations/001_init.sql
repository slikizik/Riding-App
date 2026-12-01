CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ---------------------------------------------------------------------------
-- Users & auth
-- ---------------------------------------------------------------------------
CREATE TABLE users (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  phone         text NOT NULL UNIQUE,              -- E.164, e.g. +27821234567
  name          text,
  is_admin      boolean NOT NULL DEFAULT false,
  is_blocked    boolean NOT NULL DEFAULT false,
  rating_avg    numeric(3,2),                      -- rating as a rider
  rating_count  integer NOT NULL DEFAULT 0,
  created_at    timestamptz NOT NULL DEFAULT now(),
  updated_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE otp_codes (
  phone       text PRIMARY KEY,
  code_hash   text NOT NULL,
  expires_at  timestamptz NOT NULL,
  attempts    integer NOT NULL DEFAULT 0,
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE refresh_tokens (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash  text NOT NULL UNIQUE,
  expires_at  timestamptz NOT NULL,
  revoked_at  timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX refresh_tokens_user_idx ON refresh_tokens(user_id);

-- ---------------------------------------------------------------------------
-- Pricing (one row per vehicle class; amounts in minor currency units, e.g. cents)
-- ---------------------------------------------------------------------------
CREATE TABLE fare_configs (
  vehicle_class     text PRIMARY KEY,
  display_name      text NOT NULL,
  seats             integer NOT NULL DEFAULT 4,
  base_fare         integer NOT NULL CHECK (base_fare >= 0),
  per_km            integer NOT NULL CHECK (per_km >= 0),
  per_minute        integer NOT NULL CHECK (per_minute >= 0),
  minimum_fare      integer NOT NULL CHECK (minimum_fare >= 0),
  booking_fee       integer NOT NULL DEFAULT 0 CHECK (booking_fee >= 0),
  surge_multiplier  numeric(4,2) NOT NULL DEFAULT 1.00 CHECK (surge_multiplier >= 1),
  sort_order        integer NOT NULL DEFAULT 0,
  is_active         boolean NOT NULL DEFAULT true,
  updated_at        timestamptz NOT NULL DEFAULT now()
);

-- Placeholder prices: adjust for your market in the admin panel before launch
INSERT INTO fare_configs (vehicle_class, display_name, seats, base_fare, per_km, per_minute, minimum_fare, booking_fee, sort_order) VALUES
  ('economy', 'Economy', 4, 1000,  800,  80, 3000, 200, 1),
  ('comfort', 'Comfort', 4, 1500, 1100, 110, 4500, 200, 2),
  ('xl',      'XL',      6, 2000, 1400, 140, 6000, 200, 3);

-- ---------------------------------------------------------------------------
-- Drivers
-- ---------------------------------------------------------------------------
CREATE TYPE driver_status AS ENUM ('pending', 'approved', 'rejected', 'suspended');

CREATE TABLE drivers (
  user_id         uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  status          driver_status NOT NULL DEFAULT 'pending',
  status_reason   text,
  license_number  text NOT NULL,
  vehicle_make    text NOT NULL,
  vehicle_model   text NOT NULL,
  vehicle_color   text NOT NULL,
  vehicle_plate   text NOT NULL UNIQUE,
  vehicle_year    integer,
  vehicle_class   text NOT NULL REFERENCES fare_configs(vehicle_class),
  rating_avg      numeric(3,2),
  rating_count    integer NOT NULL DEFAULT 0,
  approved_at     timestamptz,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX drivers_status_idx ON drivers(status);

-- ---------------------------------------------------------------------------
-- Rides
-- ---------------------------------------------------------------------------
CREATE TYPE ride_status AS ENUM (
  'searching',        -- looking for a driver
  'driver_assigned',  -- driver accepted, heading to pickup
  'driver_arrived',   -- driver waiting at pickup
  'in_progress',      -- rider on board
  'completed',
  'cancelled',
  'no_drivers'        -- search timed out
);

CREATE TABLE rides (
  id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  rider_id           uuid NOT NULL REFERENCES users(id),
  driver_id          uuid REFERENCES drivers(user_id),
  status             ride_status NOT NULL DEFAULT 'searching',
  vehicle_class      text NOT NULL REFERENCES fare_configs(vehicle_class),
  pickup             geography(Point, 4326) NOT NULL,
  pickup_address     text,
  dropoff            geography(Point, 4326) NOT NULL,
  dropoff_address    text,
  distance_m         integer NOT NULL,
  duration_s         integer NOT NULL,
  fare               integer NOT NULL,               -- upfront price, minor units
  currency           text NOT NULL,
  surge_multiplier   numeric(4,2) NOT NULL DEFAULT 1.00,
  payment_method     text NOT NULL DEFAULT 'cash' CHECK (payment_method IN ('cash', 'card', 'mobile_money')),
  dispatch_attempts  integer NOT NULL DEFAULT 0,
  cancelled_by       text CHECK (cancelled_by IN ('rider', 'driver', 'admin', 'system')),
  cancel_reason      text,
  requested_at       timestamptz NOT NULL DEFAULT now(),
  search_started_at  timestamptz NOT NULL DEFAULT now(), -- reset when a driver drops the ride
  assigned_at        timestamptz,
  arrived_at         timestamptz,
  started_at         timestamptz,
  completed_at       timestamptz,
  cancelled_at       timestamptz,
  updated_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX rides_rider_idx ON rides(rider_id, requested_at DESC);
CREATE INDEX rides_driver_idx ON rides(driver_id, requested_at DESC);
CREATE INDEX rides_status_idx ON rides(status);
-- Safety nets: a rider can have one open ride and a driver one assigned ride at a time
CREATE UNIQUE INDEX rides_one_active_per_rider ON rides(rider_id)
  WHERE status IN ('searching', 'driver_assigned', 'driver_arrived', 'in_progress');
CREATE UNIQUE INDEX rides_one_active_per_driver ON rides(driver_id)
  WHERE status IN ('driver_assigned', 'driver_arrived', 'in_progress');

-- Each time the dispatcher offers a ride to a driver
CREATE TYPE offer_status AS ENUM ('pending', 'accepted', 'declined', 'expired', 'cancelled');

CREATE TABLE ride_offers (
  id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  ride_id               uuid NOT NULL REFERENCES rides(id) ON DELETE CASCADE,
  driver_id             uuid NOT NULL REFERENCES drivers(user_id),
  status                offer_status NOT NULL DEFAULT 'pending',
  distance_to_pickup_m  integer,
  offered_at            timestamptz NOT NULL DEFAULT now(),
  expires_at            timestamptz NOT NULL,
  responded_at          timestamptz,
  UNIQUE (ride_id, driver_id)
);
-- One live offer per ride, and a driver only sees one offer at a time
CREATE UNIQUE INDEX ride_offers_one_pending_per_ride ON ride_offers(ride_id) WHERE status = 'pending';
CREATE UNIQUE INDEX ride_offers_one_pending_per_driver ON ride_offers(driver_id) WHERE status = 'pending';
CREATE INDEX ride_offers_expiry_idx ON ride_offers(expires_at) WHERE status = 'pending';

-- Audit trail for support and disputes
CREATE TABLE ride_events (
  id          bigserial PRIMARY KEY,
  ride_id     uuid NOT NULL REFERENCES rides(id) ON DELETE CASCADE,
  type        text NOT NULL,
  actor_id    uuid,
  data        jsonb,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ride_events_ride_idx ON ride_events(ride_id, id);

CREATE TABLE ratings (
  ride_id     uuid NOT NULL REFERENCES rides(id) ON DELETE CASCADE,
  rater_id    uuid NOT NULL REFERENCES users(id),
  ratee_id    uuid NOT NULL REFERENCES users(id),
  stars       smallint NOT NULL CHECK (stars BETWEEN 1 AND 5),
  comment     text,
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (ride_id, rater_id)
);

-- ---------------------------------------------------------------------------
-- Payments (cash now; card / mobile money providers plug in later)
-- ---------------------------------------------------------------------------
CREATE TABLE payments (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  ride_id       uuid NOT NULL UNIQUE REFERENCES rides(id),
  driver_id     uuid NOT NULL REFERENCES drivers(user_id),
  method        text NOT NULL,
  amount        integer NOT NULL,
  commission    integer NOT NULL,                 -- platform's share
  currency      text NOT NULL,
  status        text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'paid', 'failed', 'refunded')),
  provider_ref  text,
  created_at    timestamptz NOT NULL DEFAULT now(),
  updated_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payments_driver_idx ON payments(driver_id, created_at DESC);
