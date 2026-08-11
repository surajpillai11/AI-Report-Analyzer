package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.config.CorsProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * CSRF protection for the cookie-authenticated auth endpoints.
 *
 * <p>Once a refresh token lives in a cookie it becomes an <em>ambient</em> credential: the
 * browser attaches it to any request aimed at this origin, including one forged by a page the
 * user did not intend to visit. Bearer tokens never had this problem, which is why
 * {@code csrf.disable()} was correct before this change and is not correct now.
 *
 * <h2>Why a custom header rather than Spring's double-submit cookie</h2>
 *
 * <p>OWASP names the custom request header as the defense "particularly well suited for AJAX
 * or API endpoints" and notes that "no token is needed for this approach". The mechanism is
 * the CORS preflight: a request carrying a non-standard header is never a "simple" request, so
 * the browser must first ask this server for permission with an {@code OPTIONS} call, and the
 * origin allow-list refuses. A cross-site {@code <form>} - the classic CSRF vehicle - cannot
 * set a header at all, so it never gets past this filter.
 *
 * <p>Spring's {@code CookieCsrfTokenRepository} double-submit alternative was rejected for two
 * concrete reasons. First, bootstrapping: the {@code XSRF-TOKEN} cookie is a session cookie,
 * so a returning visitor whose browser was restarted has no token when the SPA fires its very
 * first refresh call, and the call fails until something safe has been fetched to mint one.
 * Second, since Spring Security 6 the {@code CsrfToken} is resolved lazily, so the cookie is
 * only written if something actually reads the token - a subtlety that produces intermittent
 * 403s in exactly the deployments where it is hardest to reproduce.
 *
 * <h2>Two layers, deliberately</h2>
 *
 * <p>OWASP is explicit that the header trick leans on correct browser preflight behaviour and
 * advises Origin verification for defense in depth, so this filter also rejects a mismatched
 * {@code Origin}. Note the honest limit that OWASP states plainly: <em>XSS defeats every CSRF
 * mitigation</em>. Same-origin script can send the header itself. This filter raises the bar
 * against cross-site forgery; it is not a substitute for output encoding and CSP.
 */
@Component
public class AuthCsrfFilter extends OncePerRequestFilter {

    /**
     * OWASP lists this among the header names that frameworks already understand. The value is
     * not validated - presence is the signal, because the CORS preflight is what actually does
     * the work. Keeping the standard name means that adding real synchronizer tokens later is
     * a server-side change only, with no client rewrite.
     */
    public static final String CSRF_HEADER = "X-CSRF-Token";

    private static final String PROTECTED_PREFIX = "/api/v1/auth/";
    private static final Set<String> SAFE_METHODS =
            Set.of(HttpMethod.GET.name(), HttpMethod.HEAD.name(), HttpMethod.OPTIONS.name());

    private final CorsProperties corsProperties;

    public AuthCsrfFilter(CorsProperties corsProperties) {
        this.corsProperties = corsProperties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return SAFE_METHODS.contains(request.getMethod())
                || !request.getRequestURI().startsWith(PROTECTED_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {

        String header = request.getHeader(CSRF_HEADER);
        if (header == null || header.isBlank()) {
            reject(response, "Missing required " + CSRF_HEADER + " header.");
            return;
        }

        // Origin is absent on same-origin requests in some browsers, so its absence cannot be
        // treated as failure without breaking legitimate traffic. When it is present it must
        // match, which is what stops an allowed-origin assumption from going unchecked.
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !corsProperties.allowedOrigins().contains(origin)) {
            reject(response, "Request origin is not allowed.");
            return;
        }

        chain.doFilter(request, response);
    }

    /** RFC 9457 problem response, matching the shape produced by the exception handler. */
    private void reject(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("""
                {"type":"https://api.report-analyzer.dev/problems/csrf-check-failed",\
                "title":"CSRF check failed","status":403,"detail":"%s"}"""
                .formatted(detail.replace("\"", "'")));
    }
}
