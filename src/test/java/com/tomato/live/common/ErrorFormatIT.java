package com.tomato.live.common;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.support.IntegrationTest;
import com.tomato.live.support.TestTokens;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@IntegrationTest
class ErrorFormatIT {

    private static final String PROBLEM_JSON = "application/problem+json";

    @Autowired WebApplicationContext context;
    @Value("${tomato.jwt.secret}") String secret;

    /** Every probe sits behind deny-by-default, so each request carries a valid bearer token. */
    private MockMvc mvc;

    @BeforeEach
    void authenticatedMockMvc() {
        String token = TestTokens.sign(secret, TestTokens.validClaims("CUSTOMER", Instant.now()));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .build();
    }

    private static void assertProblemShape(ResultActions result, int status, String code, String path) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(header().string("Content-Type", containsString(PROBLEM_JSON)))
                // RFC 9457 §3.1.1: an omitted "type" means "about:blank"; Spring 7 omits it.
                .andExpect(jsonPath("$.type").doesNotExist())
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value(path))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void apiExceptionBecomesProblemWithItsCode() throws Exception {
        var result = mvc.perform(get("/test/errors/api-exception"));

        assertProblemShape(result, 409, "ILLEGAL_TRANSITION", "/test/errors/api-exception");
        result.andExpect(jsonPath("$.detail").value("Order cannot move from PLACED to DELIVERED"));
    }

    @Test
    void validationFailureListsSnakeCaseFields() throws Exception {
        var result = mvc.perform(post("/test/errors/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"display_name\": \"\", \"item_count\": 0}"));

        assertProblemShape(result, 400, "VALIDATION_FAILED", "/test/errors/validate");
        result.andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder("display_name", "item_count")))
                .andExpect(jsonPath("$.errors[0].message").exists());
    }

    @Test
    void validRequestRoundTripsInSnakeCase() throws Exception {
        mvc.perform(post("/test/errors/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\": \"Rider One\", \"item_count\": 2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.display_name").value("Rider One"))
                .andExpect(jsonPath("$.item_count").value(2));
    }

    @Test
    void malformedJsonIsBadRequest() throws Exception {
        var result = mvc.perform(post("/test/errors/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"));

        assertProblemShape(result, 400, "MALFORMED_REQUEST", "/test/errors/validate");
    }

    @Test
    void authenticatedUnknownRouteIsNotFound() throws Exception {
        assertProblemShape(mvc.perform(get("/api/does-not-exist")), 404, "NOT_FOUND", "/api/does-not-exist");
    }

    @Test
    void wrongMethodIsMethodNotAllowed() throws Exception {
        assertProblemShape(mvc.perform(delete("/test/errors/api-exception")), 405, "METHOD_NOT_ALLOWED",
                "/test/errors/api-exception");
    }

    @Test
    void unexpectedExceptionIsGeneric500WithoutLeakingDetails() throws Exception {
        var result = mvc.perform(get("/test/errors/boom"));

        assertProblemShape(result, 500, "INTERNAL_ERROR", "/test/errors/boom");
        result.andExpect(content().string(not(containsString("secret internal detail"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }
}
