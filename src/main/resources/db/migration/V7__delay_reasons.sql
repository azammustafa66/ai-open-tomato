-- Phase 8 (M7): DelayClassifier writes orders.delay_reason. NULL until the order is first classified.
ALTER TABLE orders
    ADD CONSTRAINT orders_delay_reason_check CHECK (delay_reason IS NULL OR delay_reason IN
        ('ON_TIME', 'PAYMENT_PENDING', 'KITCHEN_DELAY', 'NO_RIDER_AVAILABLE', 'RIDER_DELAYED')),
    ADD COLUMN delay_classified_at timestamptz;

-- GET /api/ops/delays: active orders that are late, by reason.
CREATE INDEX orders_late_active_idx ON orders (delay_reason, delay_classified_at)
    WHERE delay_reason <> 'ON_TIME' AND status NOT IN ('DELIVERED', 'CANCELLED');
