package com.surajpillai.reportanalyzer.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.surajpillai.reportanalyzer.security.AccessTokenOnlyValidator;
import com.surajpillai.reportanalyzer.security.TokenService;
import com.surajpillai.reportanalyzer.web.AuthCsrfFilter;
import com.surajpillai.reportanalyzer.web.RateLimitFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Stateless resource-server security.
 *
 * <p>Deliberate choices:
 * <ul>
 *   <li>No sessions. Spring's built-in CSRF machinery stays off, but CSRF protection
 *       itself does <em>not</em>: since the refresh token moved into an httpOnly cookie
 *       there is an ambient credential to forge against, and {@link AuthCsrfFilter}
 *       covers the endpoints that consume it. Business endpoints still authenticate with
 *       a bearer header, which a cross-site request cannot set, so they need no token.
 *       The refresh cookie is scoped by {@code SameSite=Strict} as a second layer.</li>
 *   <li>{@code denyAll} as the terminal rule. New endpoints are locked by default and
 *       must be opened explicitly, rather than silently inheriting {@code authenticated}.</li>
 *   <li>CORS allow-list comes from configuration, and now runs with credentials enabled
 *       so the browser will attach the refresh cookie on the Vite dev origin. This makes
 *       the allow-list load-bearing rather than cosmetic: {@code allowedOrigins("*")}
 *       with credentials is both rejected by Spring and rejected by the browser, and any
 *       origin on this list can drive an authenticated session.</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtProperties jwtProperties;
    private final CorsProperties corsProperties;

    public SecurityConfig(JwtProperties jwtProperties, CorsProperties corsProperties) {
        this.jwtProperties = jwtProperties;
        this.corsProperties = corsProperties;
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http,
                                    JwtDecoder jwtDecoder,
                                    RateLimitFilter rateLimitFilter,
                                    AuthCsrfFilter authCsrfFilter) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                // Logout must work after the access token has expired,
                                // otherwise the cookie can never be cleared from the browser.
                                "/api/v1/auth/logout").permitAll()
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/**",
                                "/actuator/info").permitAll()
                        .requestMatchers(
                                "/v3/api-docs",
                                "/v3/api-docs/**",
                                "/swagger-ui.html",
                                "/swagger-ui/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter())))
                // After authorization, so the limiter can key on the authenticated user id
                // rather than a shared load-balancer IP - and so unauthenticated traffic is
                // rejected with 401 before it ever consumes a token from someone's bucket.
                .addFilterAfter(rateLimitFilter, AuthorizationFilter.class)
                // Before authorization but after the CORS filter, so a rejection is still
                // returned with CORS headers attached. Reject earlier and the browser reports
                // an opaque CORS failure instead of the 403, hiding the real cause.
                .addFilterBefore(authCsrfFilter, AuthorizationFilter.class)
                .build();
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimitProperties rateLimitProperties) {
        return new RateLimitFilter(rateLimitProperties);
    }

    /**
     * Suppresses the servlet container's automatic registration of the filter above.
     *
     * <p>Spring Boot registers every {@code Filter} bean with the servlet container by
     * default. Since this filter is also added to the security chain explicitly, without
     * this the request passes through it twice and consumes two tokens per call - halving
     * the effective rate limit for reasons that are extremely hard to spot in logs.
     */
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterNoAutoRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    /** Same reasoning as above: the CSRF filter is placed in the chain explicitly. */
    @Bean
    FilterRegistrationBean<AuthCsrfFilter> authCsrfFilterNoAutoRegistration(AuthCsrfFilter filter) {
        FilterRegistrationBean<AuthCsrfFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    /**
     * BCrypt at strength 12. Strength is a latency/security trade-off: 10 is the Spring
     * default, 12 costs roughly 4x more CPU per login and is the common enterprise floor.
     * Measure it under your expected login QPS before raising it further.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey()));
    }

    /**
     * Decoder used by the resource server for every protected request.
     *
     * <p>{@link AccessTokenOnlyValidator} makes this decoder reject refresh tokens outright,
     * which is what stops a 7-day refresh token from working as a 7-day API key.
     */
    @Bean
    @Primary
    JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(secretKey())
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(
                new AccessTokenOnlyValidator()));
        return decoder;
    }

    /**
     * Decoder used <em>only</em> by the refresh endpoint.
     *
     * <p>This bean exists because the two use cases want opposite things from the same key.
     * The resource-server decoder above refuses anything that is not {@code typ=access} - so
     * reusing it to validate a refresh token means the refresh endpoint rejects every token
     * ever issued to it. This decoder still verifies the signature and the standard temporal
     * claims; {@code AuthService.refresh} then asserts {@code typ=refresh} itself, so the
     * type check is tightened rather than skipped.
     */
    @Bean
    JwtDecoder refreshTokenDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(secretKey())
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefault());
        return decoder;
    }

    private SecretKeySpec secretKey() {
        return new SecretKeySpec(
                jwtProperties.secret().getBytes(StandardCharsets.UTF_8),
                "HmacSHA256");
    }

    private Converter<org.springframework.security.oauth2.jwt.Jwt, ? extends AbstractAuthenticationToken>
    jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthorityPrefix("ROLE_");
        authorities.setAuthoritiesClaimName(TokenService.CLAIM_ROLES);

        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(corsProperties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "Accept", "X-Request-Id",
                // Omit this and the preflight for every auth call fails, because the browser
                // refuses to send a header the server did not advertise as allowed.
                AuthCsrfFilter.CSRF_HEADER));
        config.setExposedHeaders(List.of("X-Request-Id"));
        // Required for the browser to send the refresh cookie from the Vite dev origin
        // (localhost:5173 to localhost:8080). In the Docker/nginx deployment everything is
        // same-origin and CORS is not involved at all.
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
