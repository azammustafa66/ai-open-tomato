package com.tomato.live.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tomato.live.support.OfflineGeminiConfig;
import com.tomato.live.support.TestcontainersConfig;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Rate limiting over HTTP with real Redis and the production limits. Own context with the limiter on: the
 * shared {@code @IntegrationTest} context turns it off so other tests never meet a 429. Every test uses its
 * own client IPs and users, so one test's buckets never affect another.
 */
@SpringBootTest(properties = {
        "tomato.rate-limit.enabled=true",
        "tomato.dispatch.workers=0",
        "tomato.support.sweep-enabled=false",
        "tomato.webhook.secret=whsec_aiopen_r2_test"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, OfflineGeminiConfig.class})
class RateLimitIT {

    private static final String REGISTER = "/api/auth/register";
    private static final String LOGIN = "/api/auth/login";
    private static final String ME = "/api/auth/me";
    private static final String PASSWORD = "correct-horse-9-battery";
    private static final int USER_BURST = 50;
    private static final int REGISTER_BURST = 20;
    private static final int LOGIN_BURST = 5;
    /** Past the burst, refill adds at most a few tokens while a test runs, never this many. */
    private static final int REFILL_SLACK = 50;
    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired StatefulRedisConnection<String, byte[]> rateLimitRedisConnection;

    private static String freshIp() {
        int n = NEXT_IP.getAndIncrement();
        return "10.20.%d.%d".formatted(n / 250, n % 250 + 1);
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static String uniqueEmail() {
        return "rl-" + UUID.randomUUID() + "@example.com";
    }

    private static String registration(String email) {
        return """
                {"email": "%s", "password": "%s", "role": "CUSTOMER"}""".formatted(email, PASSWORD);
    }

    private MockHttpServletResponse register(String email, String ip) throws Exception {
        return mvc.perform(post(REGISTER).with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content(registration(email))).andReturn().getResponse();
    }

    private MockHttpServletResponse login(String email, String password) throws Exception {
        return mvc.perform(post(LOGIN).with(from(freshIp())).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}""".formatted(email, password))).andReturn().getResponse();
    }

    private String tokenOfNewCustomer() throws Exception {
        MockHttpServletResponse response = register(uniqueEmail(), freshIp());
        assertThat(response.getStatus()).isEqualTo(201);
        return JsonPath.read(response.getContentAsString(StandardCharsets.UTF_8), "$.token");
    }

    private MockHttpServletResponse me(String token) throws Exception {
        return mvc.perform(get(ME).with(from(freshIp())).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn().getResponse();
    }

    /** Calls {@code /me} until the first 429; fails if none comes within the burst plus the slack. */
    private void exhaust(String token) throws Exception {
        for (int i = 0; i < USER_BURST + REFILL_SLACK; i++) {
            if (me(token).getStatus() == 429) {
                return;
            }
        }
        throw new AssertionError("no 429 within " + (USER_BURST + REFILL_SLACK) + " requests");
    }

    @Test
    void aSignedInUserGetsTheBurstThenA429InTheOneErrorFormat() throws Exception {
        String token = tokenOfNewCustomer();

        for (int i = 0; i < USER_BURST; i++) {
            MockHttpServletResponse response = me(token);
            assertThat(response.getStatus()).as("request %d of the burst", i + 1).isEqualTo(200);
            assertThat(response.getHeader("X-RateLimit-Remaining")).isNotNull();
        }
        exhaust(token);

        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.instance").value(ME))
                .andExpect(jsonPath("$.detail").isString());
    }

    @Test
    void eachUserHasTheirOwnBucketWhateverTheirIp() throws Exception {
        String busy = tokenOfNewCustomer();
        String quiet = tokenOfNewCustomer();

        exhaust(busy);

        assertThat(me(quiet).getStatus()).isEqualTo(200);
    }

    @Test
    void registrationIsLimitedPerClientIp() throws Exception {
        String ip = freshIp();

        for (int i = 0; i < REGISTER_BURST; i++) {
            assertThat(register(uniqueEmail(), ip).getStatus()).as("registration %d", i + 1).isEqualTo(201);
        }
        int extra = 0;
        while (register(uniqueEmail(), ip).getStatus() != 429) {
            assertThat(++extra).as("registrations past the burst before a 429").isLessThan(REFILL_SLACK);
        }

        assertThat(register(uniqueEmail(), freshIp()).getStatus()).isEqualTo(201);
    }

    @Test
    void loginIsLimitedPerEmailSoTheRightPasswordWaitsToo() throws Exception {
        String target = uniqueEmail();
        String bystander = uniqueEmail();
        register(target, freshIp());
        register(bystander, freshIp());

        for (int i = 0; i < LOGIN_BURST; i++) {
            assertThat(login(target, "wrong-password-" + i).getStatus()).as("try %d", i + 1).isEqualTo(401);
        }
        MockHttpServletResponse blocked = login(target, PASSWORD);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(JsonPath.<String>read(blocked.getContentAsString(StandardCharsets.UTF_8), "$.code"))
                .isEqualTo("RATE_LIMITED");
        assertThat(Long.parseLong(blocked.getHeader(HttpHeaders.RETRY_AFTER))).isBetween(1L, 180L);
        assertThat(login(bystander, PASSWORD).getStatus()).isEqualTo(200);
    }

    @Test
    void aSuccessfulLoginGivesItsTryBackSoOnlyFailuresCount() throws Exception {
        String email = uniqueEmail();
        register(email, freshIp());

        for (int i = 0; i < LOGIN_BURST * 3; i++) {
            assertThat(login(email, PASSWORD).getStatus()).as("correct login %d", i + 1).isEqualTo(200);
        }
        for (int i = 0; i < LOGIN_BURST; i++) {
            assertThat(login(email, "wrong-password-" + i).getStatus()).as("try %d", i + 1).isEqualTo(401);
        }

        assertThat(login(email, PASSWORD).getStatus()).isEqualTo(429);
    }

    @Test
    void theLimitersConnectionRejectsCommandsWhileDisconnectedInsteadOfQueuingThem() {
        ClientOptions options = rateLimitRedisConnection.getOptions();

        assertThat(options.getDisconnectedBehavior()).isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
        assertThat(options.getRequestQueueSize()).isLessThan(Integer.MAX_VALUE);
    }

    @Test
    void theWebhookAndHealthCheckAreNeverLimitedEvenWithAToken() throws Exception {
        String token = tokenOfNewCustomer();
        String bearer = "Bearer " + token;

        for (int i = 0; i < USER_BURST + REFILL_SLACK; i++) {
            int health = mvc.perform(get("/actuator/health").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andReturn().getResponse().getStatus();
            int webhook = mvc.perform(post("/api/payments/webhook").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus();
            assertThat(health).isEqualTo(200);
            assertThat(webhook).isNotEqualTo(429);
        }

        assertThat(me(token).getStatus()).as("exempt calls took no tokens from the user").isEqualTo(200);
    }

    @Test
    void bucketsInRedisExpireAndHoldNoRawEmailOrIp() throws Exception {
        String email = uniqueEmail();
        String ip = freshIp();
        register(email, ip);
        login(email, PASSWORD);

        Set<String> keys = redis.keys("rate-limit:*");

        assertThat(keys).isNotEmpty().allSatisfy(key -> {
            assertThat(key).doesNotContain(email).doesNotContain(ip);
            assertThat(redis.getExpire(key)).as("TTL of %s", key).isPositive();
        });
    }
}
