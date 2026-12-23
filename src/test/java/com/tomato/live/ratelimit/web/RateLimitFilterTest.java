package com.tomato.live.ratelimit.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tomato.live.ratelimit.model.RateLimitDecision;
import com.tomato.live.ratelimit.model.RateLimitPlan;
import com.tomato.live.ratelimit.service.RateLimiter;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Which requests the filter sends to the limiter, for a signed-in user. */
class RateLimitFilterTest {

    private static final String USER = "user-1";

    private final RateLimiter limiter = mock(RateLimiter.class);
    private final RateLimitFilter filter = new RateLimitFilter(limiter, mock(HandlerExceptionResolver.class));

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of()));
        when(limiter.tryAcquire(any(), any())).thenReturn(RateLimitDecision.allowed(10));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void send(String method, String path) throws Exception {
        filter.doFilter(new MockHttpServletRequest(method, path), new MockHttpServletResponse(),
                new MockFilterChain());
    }

    @ParameterizedTest(name = "{0} {1} is never limited")
    @CsvSource({
            "GET, /actuator/health",
            "GET, /actuator/health/liveness",
            "GET, /docs",
            "GET, /docs/api",
            "GET, /docs/api/swagger-config",
            "GET, /swagger-ui/index.html",
            "POST, /api/eval/actors",
            "POST, /api/payments/webhook"})
    void exemptRequestsSkipTheLimiter(String method, String path) throws Exception {
        send(method, path);

        verifyNoInteractions(limiter);
    }

    @ParameterizedTest(name = "{0} {1} spends a user token")
    @CsvSource({
            "GET, /api/auth/me",
            "POST, /docs",
            "DELETE, /actuator/health",
            "GET, /docs.json",
            "GET, /swagger-ui.html",
            "GET, /docsx",
            "GET, /api/eval/actors"})
    void everythingElseSpendsAUserToken(String method, String path) throws Exception {
        send(method, path);

        verify(limiter).tryAcquire(eq(RateLimitPlan.USER), eq(USER));
    }
}
