package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.dto.AuthDtos.AuthResponse;
import com.surajpillai.reportanalyzer.dto.AuthDtos.LoginRequest;
import com.surajpillai.reportanalyzer.dto.AuthDtos.RefreshRequest;
import com.surajpillai.reportanalyzer.dto.AuthDtos.RegisterRequest;
import com.surajpillai.reportanalyzer.dto.AuthDtos.UserResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.security.CurrentUser;
import com.surajpillai.reportanalyzer.security.RefreshTokenCookieService;
import com.surajpillai.reportanalyzer.service.AuthService;
import com.surajpillai.reportanalyzer.service.AuthService.IssuedSession;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication endpoints.
 *
 * <p>The refresh token is delivered as an httpOnly cookie and never appears in a response
 * body under the default configuration. The short-lived access token is still returned in
 * JSON, on purpose: the SPA keeps it in memory only, so it dies with the tab, and a 15-minute
 * window is a very different exposure from a 7-day one.
 *
 * <p>Every state-changing method here is behind {@link AuthCsrfFilter}, which requires the
 * {@code X-CSRF-Token} header. That is not optional bookkeeping - the moment a credential
 * became a cookie, these endpoints became forgeable.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookieService cookieService;

    public AuthController(AuthService authService, RefreshTokenCookieService cookieService) {
        this.authService = authService;
        this.cookieService = cookieService;
    }

    @PostMapping("/register")
    @Operation(summary = "Create an account; sets the refresh-token cookie",
            description = "Requires the X-CSRF-Token header. The refresh token is returned as an "
                    + "httpOnly cookie, not in the response body.")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                 HttpServletResponse response) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(issue(authService.register(request), response));
    }

    @PostMapping("/login")
    @Operation(summary = "Exchange credentials for an access token; sets the refresh-token cookie",
            description = "Requires the X-CSRF-Token header.")
    public AuthResponse login(@Valid @RequestBody LoginRequest request,
                              HttpServletResponse response) {
        return issue(authService.login(request), response);
    }

    /**
     * Rotates the access token using the refresh cookie.
     *
     * <p>The request body is optional. A browser sends nothing at all; the token arrives in
     * the cookie the browser attaches automatically.
     */
    @PostMapping("/refresh")
    @Operation(summary = "Exchange the refresh cookie for a new access token",
            description = "Requires the X-CSRF-Token header. Browsers send an empty body - the "
                    + "refresh token is read from the httpOnly cookie.")
    public AuthResponse refresh(@RequestBody(required = false) RefreshRequest request,
                                HttpServletRequest httpRequest,
                                HttpServletResponse response) {
        String token = cookieService.read(httpRequest)
                .orElseGet(() -> fallbackFromBody(request));
        return issue(authService.refresh(token), response);
    }

    /**
     * Clears the refresh cookie.
     *
     * <p>Intentionally unauthenticated and always 204. Requiring a valid access token would
     * make logout fail exactly when it matters most - after the access token has already
     * expired - stranding the cookie in the browser. Returning 204 unconditionally also avoids
     * turning logout into an oracle for whether a session existed.
     *
     * <p>Be honest about what this does and does not do: it removes the cookie from
     * <em>this</em> browser. The underlying JWT stays cryptographically valid until it expires,
     * so a copy already exfiltrated elsewhere is unaffected. Server-side invalidation requires
     * the token-family store described on {@code AuthService#refresh}.
     */
    @PostMapping("/logout")
    @Operation(summary = "Clear the refresh-token cookie",
            description = "Requires the X-CSRF-Token header. Always returns 204. Note that the "
                    + "underlying JWT is not revoked server-side.")
    public ResponseEntity<Void> logout(HttpServletResponse response) {
        cookieService.clear(response);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @Operation(summary = "Return the authenticated principal")
    public UserResponse me() {
        return authService.currentUser(CurrentUser.requireId());
    }

    /** Writes the cookie and strips the refresh token from the body unless explicitly allowed. */
    private AuthResponse issue(IssuedSession session, HttpServletResponse response) {
        cookieService.write(response, session.refreshToken());
        return cookieService.refreshTokenInBodyAllowed()
                ? session.response().withRefreshToken(session.refreshToken())
                : session.response();
    }

    private String fallbackFromBody(RefreshRequest request) {
        // Only honoured for clients that cannot hold a cookie jar. Left enabled by accident,
        // this would let an old browser build keep using the pre-cookie flow indefinitely and
        // quietly undo the change, so the check is on the server rather than in the client.
        if (cookieService.refreshTokenInBodyAllowed()
                && request != null
                && request.refreshToken() != null
                && !request.refreshToken().isBlank()) {
            return request.refreshToken();
        }
        throw new ApiExceptions.UnauthorizedException("No refresh token cookie present");
    }
}
