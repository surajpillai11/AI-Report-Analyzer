package com.surajpillai.reportanalyzer.security;

import com.surajpillai.reportanalyzer.config.AuthCookieProperties;
import com.surajpillai.reportanalyzer.config.JwtProperties;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;

/**
 * Issues, reads and clears the refresh-token cookie.
 *
 * <p>This is the whole point of the httpOnly design: the refresh token is set by the server,
 * stored by the browser, and returned automatically on subsequent requests without ever being
 * readable by JavaScript. An XSS payload can still <em>use</em> the session while the victim
 * has the page open - nothing stops that - but it cannot exfiltrate a long-lived credential
 * to replay later from the attacker's own machine, which is the difference between a
 * session-length incident and a week-long one.
 */
@Service
public class RefreshTokenCookieService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCookieService.class);

    private final AuthCookieProperties properties;
    private final Duration refreshTtl;

    public RefreshTokenCookieService(AuthCookieProperties properties, JwtProperties jwtProperties) {
        this.properties = properties;
        this.refreshTtl = jwtProperties.refreshTokenTtl();
    }

    @PostConstruct
    void logEffectiveConfiguration() {
        if (properties.hostPrefix() && !properties.secure()) {
            log.warn("app.auth.cookie.host-prefix is enabled but secure=false, so the __Host- "
                    + "prefix has been dropped. Browsers silently discard a __Host- cookie that "
                    + "is not Secure, which would make login appear to succeed and then fail on "
                    + "every subsequent request. Set secure=true once you are serving HTTPS.");
        }
        if (!properties.secure()) {
            log.warn("Refresh cookie is being issued WITHOUT the Secure attribute. This is "
                    + "acceptable for local HTTP development only - on any shared network the "
                    + "cookie travels in clear text.");
        }
        if (properties.allowRefreshTokenInBody()) {
            log.warn("app.auth.cookie.allow-refresh-token-in-body is enabled: refresh tokens are "
                    + "being returned in JSON response bodies where browser JavaScript can read "
                    + "them. Enable this only for native or CLI clients.");
        }
        log.info("Refresh cookie: name={} secure={} sameSite={} path={} maxAge={}",
                properties.effectiveName(), properties.secure(), properties.sameSite(),
                properties.path(), refreshTtl);
    }

    /**
     * Writes the refresh cookie plus a non-secret companion "session hint" cookie.
     *
     * <p>The hint exists because httpOnly cuts both ways: the SPA cannot see the refresh
     * cookie, so on a cold start it has no way to know whether a session is worth restoring.
     * Without a hint, every anonymous visitor triggers a pointless {@code POST /auth/refresh}
     * that 401s, and the app has to render a "restoring session" state before showing a login
     * form. The hint holds no token and grants no access - it is a boolean that says
     * "attempting a refresh is probably worthwhile".
     */
    public void write(HttpServletResponse response, String refreshToken) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie
                .from(properties.effectiveName(), refreshToken)
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(refreshTtl)
                .build()
                .toString());

        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie
                .from(properties.effectiveSessionHintName(), "1")
                // Readable by JavaScript on purpose - that is its entire function.
                .httpOnly(false)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(refreshTtl)
                .build()
                .toString());
    }

    /**
     * Expires both cookies.
     *
     * <p>Every attribute except {@code Max-Age} must match the cookie being replaced. A
     * clearing cookie with a different {@code Path} or {@code Secure} flag creates a
     * <em>second</em> cookie instead of overwriting the first, and the original keeps working -
     * a logout that reports success and does not log anyone out.
     */
    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie
                .from(properties.effectiveName(), "")
                .httpOnly(true)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(0)
                .build()
                .toString());

        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie
                .from(properties.effectiveSessionHintName(), "")
                .httpOnly(false)
                .secure(properties.secure())
                .sameSite(properties.sameSite())
                .path(properties.path())
                .maxAge(0)
                .build()
                .toString());
    }

    /** Reads the refresh token from the request cookies, if present. */
    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        String expected = properties.effectiveName();
        for (Cookie cookie : cookies) {
            if (expected.equals(cookie.getName())
                    && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    /** Whether the refresh token may also be returned in JSON response bodies. */
    public boolean refreshTokenInBodyAllowed() {
        return properties.allowRefreshTokenInBody();
    }
}
