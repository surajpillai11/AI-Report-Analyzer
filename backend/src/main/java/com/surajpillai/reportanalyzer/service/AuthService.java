package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.domain.AppUser;
import com.surajpillai.reportanalyzer.domain.Role;
import com.surajpillai.reportanalyzer.dto.AuthDtos.AuthResponse;
import com.surajpillai.reportanalyzer.dto.AuthDtos.LoginRequest;
import com.surajpillai.reportanalyzer.dto.AuthDtos.RegisterRequest;
import com.surajpillai.reportanalyzer.dto.AuthDtos.UserResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.AppUserRepository;
import com.surajpillai.reportanalyzer.security.TokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    /**
     * An authenticated session, with the refresh token held <em>outside</em> the response body.
     *
     * <p>The controller is the only layer that knows about HTTP cookies, so the service hands
     * the raw refresh token back separately and lets the web layer decide where it goes. This
     * also makes the safe path the default: the token cannot leak into JSON unless something
     * deliberately puts it there.
     *
     * @param response     body to serialise; its {@code refreshToken} field is always null here
     * @param refreshToken raw refresh JWT, destined for the {@code Set-Cookie} header
     */
    public record IssuedSession(AuthResponse response, String refreshToken) {
    }

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final JwtDecoder jwtDecoder;

    public AuthService(AppUserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       TokenService tokenService,
                       // Not the @Primary decoder: that one carries AccessTokenOnlyValidator
                       // and rejects every refresh token, which silently breaks this endpoint.
                       @Qualifier("refreshTokenDecoder") JwtDecoder jwtDecoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.jwtDecoder = jwtDecoder;
    }

    @Transactional
    public IssuedSession register(RegisterRequest request) {
        String email = request.email().strip().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            // Deliberately a 409 on an explicit registration endpoint. Enumeration matters
            // on login and password reset, where responses must be indistinguishable; on
            // self-service signup an honest error is the better usability trade.
            throw new ApiExceptions.ConflictException("An account with this email already exists");
        }
        AppUser user = AppUser.create(
                email,
                passwordEncoder.encode(request.password()),
                request.displayName(),
                Role.USER);
        userRepository.save(user);
        log.info("Registered user {}", user.getId());
        return issue(user);
    }

    @Transactional(readOnly = true)
    public IssuedSession login(LoginRequest request) {
        String email = request.email().strip().toLowerCase();
        AppUser user = userRepository.findByEmailIgnoreCase(email).orElse(null);

        // Hash a throwaway value when the account does not exist so the response time of a
        // bad email and a bad password are comparable. Skipping this leaks account
        // existence through a timing side channel, since BCrypt is intentionally slow.
        if (user == null) {
            passwordEncoder.encode("timing-equalizer-placeholder");
            throw new ApiExceptions.UnauthorizedException("Invalid email or password");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ApiExceptions.UnauthorizedException("Invalid email or password");
        }
        if (!user.isEnabled()) {
            throw new ApiExceptions.UnauthorizedException("This account is disabled");
        }
        return issue(user);
    }

    /**
     * Exchanges a refresh token for a fresh access token.
     *
     * <p>The {@code typ} claim is checked explicitly here. Without it, any valid access
     * token would work as a refresh token and vice versa, which collapses the entire
     * point of having two token lifetimes.
     *
     * <p>Known limitation, stated plainly: these tokens are stateless, so the token presented
     * here stays valid until it expires even though a new one is issued. This is token
     * <em>reissue</em>, not rotation, and it provides no revocation. Real rotation needs
     * server-side token-family records so a replayed ancestor can be detected and the whole
     * family invalidated. Moving the token into an httpOnly cookie does not change that.
     */
    @Transactional(readOnly = true)
    public IssuedSession refresh(String refreshToken) {
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(refreshToken);
        } catch (JwtException e) {
            throw new ApiExceptions.UnauthorizedException("Invalid or expired refresh token");
        }
        if (!TokenService.TYPE_REFRESH.equals(jwt.getClaimAsString(TokenService.CLAIM_TYPE))) {
            throw new ApiExceptions.UnauthorizedException("Supplied token is not a refresh token");
        }
        AppUser user = userRepository.findById(jwt.getSubject())
                .orElseThrow(() -> new ApiExceptions.UnauthorizedException("Account no longer exists"));
        if (!user.isEnabled()) {
            throw new ApiExceptions.UnauthorizedException("This account is disabled");
        }
        return issue(user);
    }

    @Transactional(readOnly = true)
    public UserResponse currentUser(String userId) {
        AppUser user = userRepository.findById(userId)
                .orElseThrow(() -> new ApiExceptions.UnauthorizedException("Account no longer exists"));
        return toResponse(user);
    }

    private IssuedSession issue(AppUser user) {
        AuthResponse response = new AuthResponse(
                tokenService.createAccessToken(user),
                null,
                "Bearer",
                tokenService.accessTokenTtlSeconds(),
                toResponse(user));
        return new IssuedSession(response, tokenService.createRefreshToken(user));
    }

    private UserResponse toResponse(AppUser user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getRole().name());
    }
}
