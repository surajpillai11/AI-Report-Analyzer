package com.surajpillai.reportanalyzer.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * JWT signing configuration.
 *
 * <p>The secret is required to be at least 32 bytes because HS256 keys shorter than the
 * hash output are rejected by Nimbus. Never commit a real secret - inject it via
 * {@code APP_JWT_SECRET} (env var / Kubernetes secret / Vault).
 */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(

        @NotBlank
        @Size(min = 32, message = "app.jwt.secret must be at least 32 characters for HS256")
        String secret,

        String issuer,

        Duration accessTokenTtl,

        Duration refreshTokenTtl
) {
    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "ai-report-analyzer";
        }
        if (accessTokenTtl == null) {
            accessTokenTtl = Duration.ofMinutes(15);
        }
        if (refreshTokenTtl == null) {
            refreshTokenTtl = Duration.ofDays(7);
        }
    }
}
