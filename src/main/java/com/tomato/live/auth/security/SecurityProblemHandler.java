package com.tomato.live.auth.security;

import com.tomato.live.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Renders 401 and 403 from the security filters in the app's one problem format, by handing an
 * {@link ApiException} to the MVC exception resolvers (and so to the global problem handler).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SecurityProblemHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    static final String UNAUTHORIZED = "UNAUTHORIZED";
    static final String FORBIDDEN = "FORBIDDEN";

    @Qualifier("handlerExceptionResolver")
    private final HandlerExceptionResolver resolver;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex) {
        log.debug("Unauthenticated request to {}: {}", request.getRequestURI(), ex.getMessage());
        boolean tokenRejected = ex instanceof InvalidBearerTokenException
                || ex instanceof org.springframework.security.oauth2.core.OAuth2AuthenticationException;
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, tokenRejected ? "Bearer error=\"invalid_token\"" : "Bearer");
        render(request, response, new ApiException(HttpStatus.UNAUTHORIZED, UNAUTHORIZED,
                "A valid bearer token is required"));
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex) {
        render(request, response, new ApiException(HttpStatus.FORBIDDEN, FORBIDDEN,
                "Your role is not allowed to do this"));
    }

    private void render(HttpServletRequest request, HttpServletResponse response, ApiException problem) {
        if (resolver.resolveException(request, response, null, problem) == null) {
            log.error("No resolver rendered {} for {}", problem.code(), request.getRequestURI());
            response.setStatus(problem.status().value());
        }
    }
}
