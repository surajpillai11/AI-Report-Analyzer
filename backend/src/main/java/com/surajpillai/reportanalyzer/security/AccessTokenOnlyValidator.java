package com.surajpillai.reportanalyzer.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Rejects any token whose {@code typ} claim is not {@code access}.
 *
 * <p>Without this, a refresh token - which is long-lived by design - would authenticate
 * against every protected endpoint. This is the exact class of bug that turns a 7-day
 * refresh token into a 7-day API key.
 */
public class AccessTokenOnlyValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error ERROR = new OAuth2Error(
            "invalid_token",
            "The token is not an access token",
            null);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        String type = token.getClaimAsString(TokenService.CLAIM_TYPE);
        if (TokenService.TYPE_ACCESS.equals(type)) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(ERROR);
    }
}
