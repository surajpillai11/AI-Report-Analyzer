package com.surajpillai.reportanalyzer.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 12, max = 128, message = "Password must be at least 12 characters") String password,
            @Size(max = 120) String displayName
    ) {
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {
    }

    /**
     * Optional body for {@code POST /auth/refresh}.
     *
     * <p>{@code refreshToken} is no longer {@code @NotBlank}: browsers now send the token in an
     * httpOnly cookie and post an empty body. The field survives only for non-browser clients,
     * and the server ignores it unless {@code app.auth.cookie.allow-refresh-token-in-body} is
     * on - so a stale client cannot bypass the cookie flow just by populating it.
     */
    public record RefreshRequest(
            String refreshToken
    ) {
    }

    /**
     * {@code refreshToken} is {@code null} in the default configuration and omitted from the
     * JSON entirely, because the refresh token is delivered as an httpOnly cookie that browser
     * JavaScript cannot read. Returning it here as well would hand it straight back to the
     * script context the cookie exists to keep it away from.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AuthResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresInSeconds,
            UserResponse user
    ) {
        /** Returns a copy carrying the refresh token in the body. Opt-in only. */
        public AuthResponse withRefreshToken(String token) {
            return new AuthResponse(accessToken, token, tokenType, expiresInSeconds, user);
        }
    }

    public record UserResponse(
            String id,
            String email,
            String displayName,
            String role
    ) {
    }
}
