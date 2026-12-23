-- Supabase serves the public schema through its Data API as the anon/authenticated roles.
-- RLS with no policies gives those roles zero rows. The app connects as the table owner,
-- which bypasses RLS (not FORCEd), so its queries are unaffected. Any new table needs the
-- same line; RowLevelSecurityIT fails otherwise. flyway_schema_history is left out: Flyway
-- holds a lock on it while migrating, so ALTERing it here waits forever.
ALTER TABLE users                 ENABLE ROW LEVEL SECURITY;
ALTER TABLE restaurants           ENABLE ROW LEVEL SECURITY;
ALTER TABLE riders                ENABLE ROW LEVEL SECURITY;
ALTER TABLE orders                ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_items           ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_events          ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_keys      ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_events        ENABLE ROW LEVEL SECURITY;
ALTER TABLE offers                ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispatch_jobs         ENABLE ROW LEVEL SECURITY;
