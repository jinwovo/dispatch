-- dispatch :: initial schema
-- Spatial backbone: PostGIS geometry(Point, 4326) + GIST indexes.
-- Surrogate UUID PKs only (no @IdClass — Hibernate 7 / Boot 4.1 bootstrap issue).

CREATE EXTENSION IF NOT EXISTS postgis;

-- A depot is where vehicles start/end their routes.
CREATE TABLE depot (
    id          UUID PRIMARY KEY,
    name        VARCHAR(120)            NOT NULL,
    location    geometry(Point, 4326)  NOT NULL,
    created_at  TIMESTAMPTZ             NOT NULL DEFAULT now()
);

-- Delivery vehicles: capacity + shift (time window) constraints feed the VRP.
CREATE TABLE vehicle (
    id           UUID PRIMARY KEY,
    depot_id     UUID                   NOT NULL REFERENCES depot(id),
    name         VARCHAR(120)           NOT NULL,
    capacity     INTEGER                NOT NULL CHECK (capacity > 0),
    shift_start  TIME                   NOT NULL DEFAULT '09:00',
    shift_end    TIME                   NOT NULL DEFAULT '21:00',
    created_at   TIMESTAMPTZ            NOT NULL DEFAULT now()
);

-- Candidate delivery destinations, seeded from real 소상공인 상가(상권) coordinates.
CREATE TABLE delivery_point (
    id          UUID PRIMARY KEY,
    name        VARCHAR(200)            NOT NULL,
    address     VARCHAR(300),
    category    VARCHAR(120),
    location    geometry(Point, 4326)  NOT NULL,
    source      VARCHAR(60),
    created_at  TIMESTAMPTZ             NOT NULL DEFAULT now()
);
CREATE INDEX idx_delivery_point_location ON delivery_point USING GIST (location);
CREATE INDEX idx_delivery_point_category ON delivery_point (category);

-- Orders the demand generator emits; the dispatcher assigns these to vehicles.
CREATE TABLE delivery_order (
    id                 UUID PRIMARY KEY,
    delivery_point_id  UUID            NOT NULL REFERENCES delivery_point(id),
    demand             INTEGER         NOT NULL DEFAULT 1 CHECK (demand > 0),
    ready_time         TIMESTAMPTZ,
    due_time           TIMESTAMPTZ,
    status             VARCHAR(30)     NOT NULL DEFAULT 'PENDING',
    created_at         TIMESTAMPTZ     NOT NULL DEFAULT now()
);
CREATE INDEX idx_delivery_order_status ON delivery_order (status);
