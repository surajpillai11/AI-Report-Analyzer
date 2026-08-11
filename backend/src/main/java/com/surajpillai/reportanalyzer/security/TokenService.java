package com.surajpillai.reportanalyzer.security;

import com.surajpillai.reportanalyzer.config.JwtProperties;
import com.surajpillai.reportanalyzer.domain.AppUser;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Mints access and refresh tokens.
 *
 * <p>Design notes:
 * <ul>
 *   <li>Short-lived access tokens (minutes) + longer refresh tokens. A stolen access
 *       token expires on its own; revocation only needs to target refresh tokens.</li>
 *   <li>The {@code typ} claim distinguishes the two so a refresh token can never be
 *       replayed as an access token against a business endpoint - a real and frequently
 *       shipped vulnerability in hand-rolled JWT setups.</li>
 *   <li>HS256 with a shared secret is fine for a single-service deployment. The moment a
 *       second service needs to verify these tokens, move to RS256/ES256 with a published
 *       JWKS so verifiers never hold signing material.</li>
 * </ul>
 */
@Service
public class TokenService {

    public static final String CLAIM_TYPE = "typ";
    public static final String CLAIM_ROLES = "roles";
    public static final String CLAIM_EMAIL = "email";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;

    public TokenService(JwtEncoder jwtEncoder, JwtProperties properties) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
    }

    public String createAccessToken(AppUser user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(user.getId())
                .issuedAt(now)
                .expiresAt(now.plus(properties.accessTokenTtl()))
                .claim(CLAIM_TYPE, TYPE_ACCESS)
                .claim(CLAIM_EMAIL, user.getEmail())
                .claim(CLAIM_ROLES, List.of(user.getRole().name()))
                .build();
        return encode(claims);
    }

    public String createRefreshToken(AppUser user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(user.getId())
                .issuedAt(now)
                .expiresAt(now.plus(properties.refreshTokenTtl()))
                .claim(CLAIM_TYPE, TYPE_REFRESH)
                .build();
        return encode(claims);
    }

    public long accessTokenTtlSeconds() {
        return properties.accessTokenTtl().toSeconds();
    }

    private String encode(JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
