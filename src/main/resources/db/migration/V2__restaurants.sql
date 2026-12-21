-- One restaurant per RESTAURANT user. Location is fixed; it is where riders pick up.
CREATE TABLE restaurants (
    id         uuid             PRIMARY KEY,
    user_id    uuid             NOT NULL UNIQUE REFERENCES users (id),
    name       text             NOT NULL,
    lat        double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng        double precision NOT NULL CHECK (lng BETWEEN -180 AND 180),
    created_at timestamptz      NOT NULL DEFAULT now()
);
