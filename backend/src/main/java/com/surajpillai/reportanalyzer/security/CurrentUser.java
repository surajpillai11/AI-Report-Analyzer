package com.surajpillai.reportanalyzer.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Single accessor for "who is calling". Every data access path derives the tenant from
 * here, never from a request parameter or body field.
 */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static String requireId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String subject = jwt.getSubject();
            if (subject != null && !subject.isBlank()) {
                return subject;
            }
        }
        throw new IllegalStateException("No authenticated principal in the security context");
    }
}
