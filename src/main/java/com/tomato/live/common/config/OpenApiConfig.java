package com.tomato.live.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * API metadata for the OpenAPI document served at {@code /docs/api} (Swagger UI at {@code /docs}). A visitor who
 * opens the bare host ({@code GET /}) is redirected to the Swagger UI.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig implements WebMvcConfigurer {

    private static final String BEARER_AUTH = "bearerAuth";
    private static final String SWAGGER_UI_PATH = "/docs";

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/", SWAGGER_UI_PATH);
    }

    @Bean
    OpenAPI tomatoLiveOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Tomato Live API")
                .version("v1")
                .description("Orders, payments, rider locations, dispatch, live tracking and AI support. "
                        + "Errors use RFC 9457 problem+json with a `code` field."))
                .components(new Components().addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }
}
