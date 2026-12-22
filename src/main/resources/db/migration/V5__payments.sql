-- Phase 4: payment webhook events.

-- PAYMENT order events are written by the system (the payment provider), so they have no actor user.
ALTER TABLE order_events ALTER COLUMN actor_id DROP NOT NULL;

-- One row per provider event id: the primary key is the replay guard (INSERT ... ON CONFLICT DO NOTHING).
-- order_id is the raw value from the payload (it may not be a UUID or name a real order), so it has no FK.
-- outcome is filled in by the same transaction that claims the row.
CREATE TABLE payment_events (
    event_id     text        PRIMARY KEY CHECK (length(event_id) BETWEEN 1 AND 255),
    type         text        NOT NULL,
    order_id     text,
    amount_cents bigint,
    outcome      text        CHECK (outcome IN ('APPLIED', 'AMOUNT_MISMATCH', 'UNKNOWN_ORDER', 'IGNORED_TYPE',
                                                'ALREADY_PAID', 'ORDER_CANCELLED')),
    received_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payment_events_order_idx ON payment_events (order_id);
