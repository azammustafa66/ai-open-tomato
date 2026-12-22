-- Phase 6: dispatch. Offers to riders and the Postgres job queue that drives the dispatch workers.

-- One row per offer of an order to a rider. state moves only by compare-and-set:
-- PENDING -> ACCEPTED (rider accepts before expires_at), PENDING -> EXPIRED (timeout job, at/after expires_at),
-- PENDING/ACCEPTED -> CANCELLED (order cancelled, or the order changed under an accept).
-- expires_at and decided_at come from the database clock, never the app's.
CREATE TABLE offers (
    id         uuid        PRIMARY KEY,
    order_id   uuid        NOT NULL REFERENCES orders (id),
    rider_id   uuid        NOT NULL REFERENCES riders (id),
    state      text        NOT NULL CHECK (state IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'CANCELLED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    decided_at timestamptz,
    CONSTRAINT offers_decided_iff_final CHECK ((state = 'PENDING') = (decided_at IS NULL))
);

-- Backstops for the compare-and-set SQL: at most one open offer and one accepted offer per order.
CREATE UNIQUE INDEX offers_one_pending ON offers (order_id) WHERE state = 'PENDING';
CREATE UNIQUE INDEX offers_one_accepted ON offers (order_id) WHERE state = 'ACCEPTED';
-- GET /api/riders/{id}/offers.
CREATE INDEX offers_pending_by_rider ON offers (rider_id) WHERE state = 'PENDING';
-- "No earlier offer of this order to this rider" in candidate filtering.
CREATE INDEX offers_order_rider ON offers (order_id, rider_id);

-- The work queue. Workers claim due rows with FOR UPDATE SKIP LOCKED and a lease (locked_until); a row is
-- deleted when its work is done. DISPATCH: find a rider for a READY order. OFFER_TIMEOUT: expire one offer.
CREATE TABLE dispatch_jobs (
    id           bigserial   PRIMARY KEY,
    kind         text        NOT NULL CHECK (kind IN ('DISPATCH', 'OFFER_TIMEOUT')),
    order_id     uuid        NOT NULL REFERENCES orders (id),
    offer_id     uuid        REFERENCES offers (id),
    run_at       timestamptz NOT NULL DEFAULT now(),
    locked_until timestamptz,
    attempts     integer     NOT NULL DEFAULT 0,
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT dispatch_jobs_offer_iff_timeout CHECK ((kind = 'OFFER_TIMEOUT') = (offer_id IS NOT NULL))
);

-- Enqueueing is idempotent: one DISPATCH job per order, one OFFER_TIMEOUT job per offer.
CREATE UNIQUE INDEX dispatch_jobs_one_dispatch ON dispatch_jobs (order_id) WHERE kind = 'DISPATCH';
CREATE UNIQUE INDEX dispatch_jobs_one_timeout ON dispatch_jobs (offer_id) WHERE kind = 'OFFER_TIMEOUT';
CREATE INDEX dispatch_jobs_run_at ON dispatch_jobs (run_at);
