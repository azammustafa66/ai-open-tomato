-- One rider per RIDER user. load = orders assigned plus pending offers (capacity is reserved when an
-- offer is created). Every change is a compare-and-set:
--   UPDATE riders SET load = load + 1 WHERE id = ? AND load < capacity
-- The CHECK is the backstop if a statement ever gets that guard wrong.
CREATE TABLE riders (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL UNIQUE REFERENCES users (id),
    capacity   integer     NOT NULL CHECK (capacity > 0),
    load       integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT riders_load_within_capacity CHECK (load BETWEEN 0 AND capacity)
);
