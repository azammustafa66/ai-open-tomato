package com.tomato.live.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Full application context against Testcontainers Postgres + Redis. Every integration test uses
 * this same annotation so Spring's context cache shares one context (and one pair of containers).
 * The eval hook is on here because later phases create their actors through it, and an admin is
 * seeded with {@link #ADMIN_EMAIL} / {@link #ADMIN_PASSWORD}. Background dispatch workers are off: dispatch
 * tests run the worker themselves, so no test races a poller it cannot see.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "tomato.eval.enabled=true",
        "tomato.rate-limit.enabled=false",
        "tomato.dispatch.workers=0",
        "tomato.support.sweep-enabled=false",
        "tomato.webhook.secret=whsec_aiopen_r2_test",
        "tomato.admin.email=" + IntegrationTest.ADMIN_EMAIL,
        "tomato.admin.password=" + IntegrationTest.ADMIN_PASSWORD})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, OfflineGeminiConfig.class})
public @interface IntegrationTest {

    String ADMIN_EMAIL = "admin@tomato.test";
    String ADMIN_PASSWORD = "admin-passw0rd-for-tests";
}
