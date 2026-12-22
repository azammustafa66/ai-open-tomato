package com.tomato.live.auth;

import static com.tomato.live.support.TestTokens.sign;
import static com.tomato.live.support.TestTokens.tampered;
import static com.tomato.live.support.TestTokens.unsigned;
import static com.tomato.live.support.TestTokens.validClaims;
import static com.tomato.live.support.TestTokens.with;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.jayway.jsonpath.JsonPath;
import com.tomato.live.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Every way a bearer token can be missing or wrong gives the same 401 problem; open routes need none. */
@IntegrationTest
class BearerTokenIT {

    private static final String ME = "/api/auth/me";
    private static final String OTHER_SECRET = "a-completely-different-secret-of-32-bytes+";

    @Autowired MockMvc mvc;
    @Value("${tomato.jwt.secret}") String secret;

    private static void assertUnauthorized(ResultActions result, String path) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("application/problem+json")))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Bearer")))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value(path))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void missingTokenIsUnauthorizedProblem() throws Exception {
        assertUnauthorized(mvc.perform(get(ME)), ME);
    }

    @Test
    void nonBearerSchemeIsUnauthorized() throws Exception {
        assertUnauthorized(mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")), ME);
    }

    static Stream<Arguments> badTokens() {
        return Stream.of(
                Arguments.of("garbage", "not-a-jwt"),
                Arguments.of("three junk segments", "abc.def.ghi"),
                Arguments.of("wrong secret", "WRONG_SECRET"),
                Arguments.of("expired well past skew", "EXPIRED"),
                Arguments.of("tampered payload", "TAMPERED"),
                Arguments.of("alg none", "UNSIGNED"),
                Arguments.of("unknown role", "ROLE_HACKER"),
                Arguments.of("missing role", "NO_ROLE"),
                Arguments.of("missing actor_id", "NO_ACTOR"),
                Arguments.of("actor_id not a uuid", "BAD_ACTOR"),
                Arguments.of("sub not a uuid", "BAD_SUB"),
                Arguments.of("missing exp", "NO_EXP"));
    }

    private String tokenFor(String kind) {
        Instant now = Instant.now();
        Map<String, Object> good = validClaims("CUSTOMER", now);
        return switch (kind) {
            case "WRONG_SECRET" -> sign(OTHER_SECRET, good);
            case "EXPIRED" -> sign(secret, with(with(good, "iat", Date.from(now.minusSeconds(7_200))),
                    "exp", Date.from(now.minusSeconds(600))));
            case "TAMPERED" -> tampered(secret, good, with(good, "role", "ADMIN"));
            case "UNSIGNED" -> unsigned(with(good, "role", "ADMIN"));
            case "ROLE_HACKER" -> sign(secret, with(good, "role", "HACKER"));
            case "NO_ROLE" -> sign(secret, with(good, "role", null));
            case "NO_ACTOR" -> sign(secret, with(good, "actor_id", null));
            case "BAD_ACTOR" -> sign(secret, with(good, "actor_id", "rider-7"));
            case "BAD_SUB" -> sign(secret, with(good, "sub", "someone"));
            case "NO_EXP" -> sign(secret, with(good, "exp", null));
            default -> kind;
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badTokens")
    void badTokenIsUnauthorizedProblem(String name, String kind) throws Exception {
        assertUnauthorized(mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(kind))), ME);
    }

    @Test
    void tokenExpiredWithinTheSixtySecondSkewIsStillAccepted() throws Exception {
        Instant now = Instant.now();
        Map<String, Object> claims = with(with(validClaims("RIDER", now), "iat", Date.from(now.minusSeconds(3_600))),
                "exp", Date.from(now.minusSeconds(20)));

        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(secret, claims)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("RIDER"));
    }

    @Test
    void validHandBuiltTokenIsAcceptedAndExposesItsClaims() throws Exception {
        Map<String, Object> claims = validClaims("RESTAURANT", Instant.now());

        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(secret, claims)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(claims.get("sub")))
                .andExpect(jsonPath("$.role").value("RESTAURANT"))
                .andExpect(jsonPath("$.actor_id").value(claims.get("actor_id")));
    }

    @Test
    void anonymousRequestToUnknownRouteIsUnauthorizedNotNotFound() throws Exception {
        assertUnauthorized(mvc.perform(get("/api/does-not-exist")), "/api/does-not-exist");
    }

    @Test
    void evalIssuedTokensWorkAgainstAProtectedEndpoint() throws Exception {
        String json = mvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders": 1, "restaurants": 1, "customers": 1,
                                 "near": {"lat": 12.9716, "lng": 77.5946}}"""))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, String> roleByKind = Map.of("riders", "RIDER", "restaurants", "RESTAURANT", "customers", "CUSTOMER");
        for (var entry : roleByKind.entrySet()) {
            List<Map<String, Object>> actors = JsonPath.read(json, "$." + entry.getKey());
            Map<String, Object> actor = actors.getFirst();
            mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + actor.get("token")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value(entry.getValue()))
                    .andExpect(jsonPath("$.actor_id").value(actor.get("id")))
                    .andExpect(jsonPath("$.user_id").exists());
        }
    }

    @Test
    void healthIsOpen() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void apiDocsAreOpen() throws Exception {
        mvc.perform(get("/docs/api")).andExpect(status().isOk());
        mvc.perform(get("/docs")).andExpect(status().is3xxRedirection());
    }

    @Test
    void authEndpointsAreOpenAndReachValidation() throws Exception {
        for (String path : List.of("/api/auth/register", "/api/auth/login")) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }
}
