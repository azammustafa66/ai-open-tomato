package com.tomato.live.tracking;

import com.tomato.live.support.IntegrationTest;
import com.tomato.live.support.TestcontainersConfig;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * The tracking ITs share this one context: a real server on a random port (SSE is read over real HTTP, so the
 * servlet async dispatch and security run for real) and a short heartbeat. Otherwise like {@link IntegrationTest}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "tomato.eval.enabled=true",
        "tomato.dispatch.workers=0",
        "tomato.support.sweep-enabled=false",
        "tomato.webhook.secret=whsec_aiopen_r2_test",
        "tomato.admin.email=" + IntegrationTest.ADMIN_EMAIL,
        "tomato.admin.password=" + IntegrationTest.ADMIN_PASSWORD,
        "tomato.tracking.heartbeat-interval=" + TrackingIntegrationTest.HEARTBEAT})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@interface TrackingIntegrationTest {

    String HEARTBEAT = "300ms";
}
