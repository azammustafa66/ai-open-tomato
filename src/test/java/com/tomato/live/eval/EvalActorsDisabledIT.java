package com.tomato.live.eval;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.tomato.live.support.OfflineGeminiConfig;
import com.tomato.live.support.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Own context (flag off), so it does not use the shared {@code @IntegrationTest} context. */
@SpringBootTest(properties = {"tomato.eval.enabled=false", "tomato.webhook.secret=whsec_aiopen_r2_test"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, OfflineGeminiConfig.class})
class EvalActorsDisabledIT {

    @Autowired MockMvc mvc;

    @Test
    void hookIsNotFoundWhenTheFlagIsOff() throws Exception {
        mvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"riders\": 1, \"near\": {\"lat\": 12.9, \"lng\": 77.5}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
