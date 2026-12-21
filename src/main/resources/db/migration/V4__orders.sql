-- Orders and their lifecycle. Every status change is a compare-and-set on (id, status), with extra guards
-- per transition (payment, owning restaurant, assigned rider); version counts successful changes.
CREATE TABLE orders (
    id             uuid             PRIMARY KEY,
    customer_id    uuid             NOT NULL REFERENCES users (id),
    restaurant_id  uuid             NOT NULL REFERENCES restaurants (id),
    status         text             NOT NULL
        CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    payment_status text             NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING', 'PAID')),
    total_cents    bigint           NOT NULL CHECK (total_cents > 0),
    delivery_lat   double precision CHECK (delivery_lat BETWEEN -90 AND 90),
    delivery_lng   double precision CHECK (delivery_lng BETWEEN -180 AND 180),
    rider_id       uuid             REFERENCES riders (id),
    assigned_at    timestamptz,
    ready_at       timestamptz,
    delay_reason   text,
    version        integer          NOT NULL DEFAULT 0,
    created_at     timestamptz      NOT NULL DEFAULT now(),
    updated_at     timestamptz      NOT NULL DEFAULT now(),
    CONSTRAINT orders_delivery_complete CHECK ((delivery_lat IS NULL) = (delivery_lng IS NULL))
);

CREATE INDEX orders_status_idx ON orders (status);
CREATE INDEX orders_active_rider_idx ON orders (rider_id) WHERE status IN ('READY', 'PICKED_UP');

-- Line items in the order the customer sent them (position), prices in integer cents.
CREATE TABLE order_items (
    order_id    uuid     NOT NULL REFERENCES orders (id),
    position    smallint NOT NULL,
    name        text     NOT NULL,
    quantity    integer  NOT NULL CHECK (quantity BETWEEN 1 AND 100),
    price_cents bigint   NOT NULL CHECK (price_cents > 0),
    PRIMARY KEY (order_id, position)
);

-- One row per (customer, Idempotency-Key). Concurrent creates race on this PK with
-- INSERT ... ON CONFLICT DO NOTHING, so exactly one of them creates the order. The key row is inserted
-- before its order in the same transaction, hence the deferred foreign key. Keys never expire.
CREATE TABLE idempotency_keys (
    customer_id  uuid        NOT NULL REFERENCES users (id),
    key          text        NOT NULL,
    request_hash text        NOT NULL,
    order_id     uuid        NOT NULL REFERENCES orders (id) DEFERRABLE INITIALLY DEFERRED,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (customer_id, key)
);

-- Audit trail of every creation and status change; also the grounding source for AI support.
CREATE TABLE order_events (
    id          bigserial   PRIMARY KEY,
    order_id    uuid        NOT NULL REFERENCES orders (id),
    type        text        NOT NULL,
    from_status text,
    to_status   text,
    actor_role  text        NOT NULL,
    actor_id    uuid        NOT NULL,
    data        jsonb,
    at          timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX order_events_order_idx ON order_events (order_id, id);
