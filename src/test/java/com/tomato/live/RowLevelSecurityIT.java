package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.tomato.live.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Supabase exposes the {@code public} schema through its Data API. Every table has RLS on with no policies, so that
 * API's roles see nothing, while the app (the table owner) is unaffected. {@code flyway_schema_history} is exempt:
 * Flyway locks it while migrating, so a migration cannot alter it, and it holds only migration names.
 */
@IntegrationTest
class RowLevelSecurityIT {

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    @Test
    void everyPublicTableHasRowLevelSecurityOn() {
        List<String> tables = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')""")
                .query(String.class).list();
        List<String> withoutRls = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND NOT c.relrowsecurity
                   AND c.relname <> 'flyway_schema_history'
                 ORDER BY c.relname""")
                .query(String.class).list();

        assertThat(tables).contains("users", "orders", "payment_events", "offers", "dispatch_jobs");
        assertThat(withoutRls).as("public tables without row level security").isEmpty();
    }

    @Test
    void rlsIsNotForcedSoTheOwningAppStillSeesItsRows() {
        List<String> forced = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND c.relforcerowsecurity""")
                .query(String.class).list();

        assertThat(forced).isEmpty();
    }

    @Test
    void aNonOwnerRoleWithTableGrantsStillSeesNoRows() {
        long[] ownerSees = new long[1];
        Long visible = tx.execute(status -> {
            status.setRollbackOnly();
            jdbc.sql("INSERT INTO users (id, role) VALUES (gen_random_uuid(), 'CUSTOMER')").update();
            ownerSees[0] = jdbc.sql("SELECT count(*) FROM users").query(Long.class).single();
            jdbc.sql("""
                    DO $$ BEGIN
                      IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'rls_probe') THEN
                        CREATE ROLE rls_probe NOLOGIN;
                      END IF;
                    END $$""").update();
            jdbc.sql("GRANT USAGE ON SCHEMA public TO rls_probe").update();
            jdbc.sql("GRANT SELECT ON users TO rls_probe").update();
            jdbc.sql("SET LOCAL ROLE rls_probe").update();
            return jdbc.sql("SELECT count(*) FROM users").query(Long.class).single();
        });

        assertThat(ownerSees[0]).isPositive();
        assertThat(visible).isZero();
    }
}
