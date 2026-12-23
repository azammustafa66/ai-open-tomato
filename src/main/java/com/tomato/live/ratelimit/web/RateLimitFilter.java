package com.tomato.live.ratelimit.web;

import com.tomato.live.common.exception.TooManyRequestsException;
import com.tomato.live.ratelimit.model.RateLimitDecision;
import com.tomato.live.ratelimit.model.RateLimitPlan;
import com.tomato.live.ratelimit.service.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Limits each signed-in user to their {@link RateLimitPlan#USER} bucket and registration to
 * {@link RateLimitPlan#REGISTER} per client IP. The eval hook, payment webhook, health check and docs are
 * never limited; login is limited per email by the auth service. A 429 goes through the MVC exception
 * resolvers, so it has the app's one error format and a {@code Retry-After} header.
 */
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String REMAINING_HEADER = "X-RateLimit-Remaining";
    private static final String REGISTER_PATH = "/api/auth/register";
    private static final Set<String> EXEMPT_POSTS = Set.of("/api/eval/actors", "/api/payments/webhook");
    /** Read-only pages, exempt for GET only: the path itself or anything below it. */
    private static final List<String> EXEMPT_GET_PREFIXES = List.of("/actuator/health", "/docs", "/swagger-ui");

    private final RateLimiter limiter;
    private final HandlerExceptionResolver resolver;

    public RateLimitFilter(RateLimiter limiter, HandlerExceptionResolver resolver) {
        this.limiter = limiter;
        this.resolver = resolver;
    }

    private record Limit(RateLimitPlan plan, String subject) {}

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<Limit> limit = limitFor(request);
        if (limit.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        RateLimitDecision decision = limiter.tryAcquire(limit.get().plan(), limit.get().subject());
        if (decision.remainingKnown()) {
            response.setHeader(REMAINING_HEADER, Long.toString(decision.remaining()));
        }
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        reject(request, response, decision);
    }

    private static Optional<Limit> limitFor(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        HttpMethod method = HttpMethod.valueOf(request.getMethod());
        if (isExempt(method, path)) {
            return Optional.empty();
        }
        if (HttpMethod.POST.equals(method) && path.equals(REGISTER_PATH)) {
            return Optional.of(new Limit(RateLimitPlan.REGISTER, request.getRemoteAddr()));
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }
        return Optional.of(new Limit(RateLimitPlan.USER, auth.getName()));
    }

    private static boolean isExempt(HttpMethod method, String path) {
        if (HttpMethod.POST.equals(method)) {
            return EXEMPT_POSTS.contains(path);
        }
        return HttpMethod.GET.equals(method) && EXEMPT_GET_PREFIXES.stream()
                .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, RateLimitDecision decision) {
        var problem = new TooManyRequestsException(RateLimiter.wholeSecondsAtLeastOne(decision.retryAfter()));
        log.debug("Rate limited {} {}", request.getMethod(), request.getRequestURI());
        if (resolver.resolveException(request, response, null, problem) == null) {
            log.error("No resolver rendered {} for {}", problem.code(), request.getRequestURI());
            response.setStatus(problem.status().value());
        }
    }
}
