-- Accounts for all four roles. Eval-hook actors may have no email/password (token only).
CREATE TABLE users (
    id            uuid        PRIMARY KEY,
    email         text        UNIQUE,
    password_hash text,
    role          text        NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    created_at    timestamptz NOT NULL DEFAULT now()
);
