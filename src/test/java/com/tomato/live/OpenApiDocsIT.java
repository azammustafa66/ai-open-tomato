package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tomato.live.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class OpenApiDocsIT {

    @Autowired MockMvc mvc;

    @Test
    void openApiJsonIsServedUnderDocs() throws Exception {
        mvc.perform(get("/docs/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.info.title").value("Tomato Live API"));
    }

    @Test
    void theDocsOpenWithAWalkthroughOfAWholeOrder() throws Exception {
        String description = JsonPath.read(
                mvc.perform(get("/docs/api")).andReturn().getResponse().getContentAsString(), "$.info.description");

        assertThat(description).contains("How to test",
                "/api/eval/actors", "/api/auth/register", "/api/restaurants", "Idempotency-Key",
                "/api/payments/webhook", "X-Signature", "/api/riders/{id}/location", "/api/riders/{id}/offers",
                "/api/orders/{id}/track", "/api/support/ask");
    }

    @Test
    void swaggerUiIsReachableAtDocs() throws Exception {
        MockHttpServletResponse docs = mvc.perform(get("/docs")).andReturn().getResponse();

        assertThat(docs.getStatus()).isEqualTo(302);
        String uiPage = docs.getRedirectedUrl();
        assertThat(uiPage).contains("swagger-ui");
        mvc.perform(get(uiPage)).andExpect(status().isOk());
    }

    @Test
    void theRootRedirectsAnonymousVisitorsToTheDocs() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/docs"));
    }

    @Test
    void onlyGetIsOpenOnTheRoot() throws Exception {
        mvc.perform(post("/")).andExpect(status().isUnauthorized());
    }
}
