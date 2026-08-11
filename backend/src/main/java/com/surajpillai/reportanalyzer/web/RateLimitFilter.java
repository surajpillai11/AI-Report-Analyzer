package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.config.RateLimitProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-principal token bucket in front of the model-invoking endpoints.
 *
 * <p><b>Why this exists at all.</b> Every call to the chat and summary endpoints spends
 * real money at a third-party provider. Without a limiter, one enthusiastic client - or
 * one leaked token - is an unbounded bill, and the provider's own 429s will arrive as
 * opaque failures for every other user at the same time. Rate limiting is a cost control
 * before it is a security control.
 *
 * <p><b>What this is not.</b> The state lives in a {@link ConcurrentHashMap}, so each
 * replica enforces its own quota: three pods mean roughly three times the configured
 * limit, and a restart resets everyone. That is an acceptable, honest trade for a single
 * node. For a real cluster, move the counter to Redis (Bucket4j has a Redis backend) or
 * push the limit out to the API gateway, which is where it usually belongs.
 *
 * <p><b>Placement.</b> Deliberately not a {@code @Component}. This filter reads the
 * authenticated principal, so it must run <em>inside</em> Spring Security's chain, after
 * {@code AuthorizationFilter} - see {@code SecurityConfig}. A plain {@code @Component}
 * filter is registered directly with the servlet container, where it executes before the
 * security chain has populated the {@code SecurityContext}; every request would then fall
 * back to IP-based keying and the per-user quota would silently never apply.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimitProperties properties;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!properties.enabled()) {
            return true;
        }
        String path = request.getRequestURI();
        // Only guard the endpoints that cost money. Listing documents is cheap and
        // throttling it just makes the UI feel broken.
        return !(path.startsWith("/api/v1/chat") || path.contains("/summary"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String key = resolveKey(request);
        Bucket bucket = buckets.computeIfAbsent(key,
                k -> new Bucket(properties.capacity(), properties.refillPeriod()));

        if (!bucket.tryConsume()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            // Retry-After is not decoration. Without it clients busy-loop, which converts a
            // rate-limit event into a self-inflicted load spike.
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(properties.refillPeriod().toSeconds()));
            response.getWriter().write("""
                    {"type":"about:blank","title":"Too Many Requests","status":429,\
                    "detail":"Rate limit exceeded for AI endpoints. Please slow down."}""");
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Keys on the authenticated subject where available, falling back to remote address.
     *
     * <p>Note the fallback is weak behind a proxy: every request appears to come from the
     * load balancer. If these endpoints are ever opened to anonymous traffic, configure
     * {@code ForwardedHeaderFilter} and trust {@code X-Forwarded-For} only from known
     * proxies - trusting it blindly lets a client forge a fresh identity per request.
     */
    private String resolveKey(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken().getSubject() != null) {
            return "user:" + jwtAuth.getToken().getSubject();
        }
        return "ip:" + request.getRemoteAddr();
    }

    /** Minimal fixed-capacity bucket refilled in whole windows. */
    private static final class Bucket {

        private final int capacity;
        private final Duration period;
        private int tokens;
        private Instant windowStart;

        Bucket(int capacity, Duration period) {
            this.capacity = capacity;
            this.period = period;
            this.tokens = capacity;
            this.windowStart = Instant.now();
        }

        synchronized boolean tryConsume() {
            Instant now = Instant.now();
            if (Duration.between(windowStart, now).compareTo(period) >= 0) {
                tokens = capacity;
                windowStart = now;
            }
            if (tokens > 0) {
                tokens--;
                return true;
            }
            return false;
        }
    }
}
