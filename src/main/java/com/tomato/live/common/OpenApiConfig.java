package com.tomato.live.common;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** API metadata for the OpenAPI document served at {@code /docs/api} (Swagger UI at {@code /docs}). */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI tomatoLiveOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Tomato Live API")
                .version("v1")
                .description("Orders, payments, rider locations, dispatch, live tracking and AI support. "
                        + "Errors use RFC 9457 problem+json with a `code` field."));
    }
}
