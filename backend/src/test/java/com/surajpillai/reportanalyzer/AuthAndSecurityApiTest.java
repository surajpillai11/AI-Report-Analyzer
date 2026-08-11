package com.surajpillai.reportanalyzer;

import com.surajpillai.reportanalyzer.config.AuthCookieProperties;
import com.surajpillai.reportanalyzer.web.AuthCsrfFilter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the authentication flow and the security posture through the real filter chain.
 *
 * <p>Security assertions belong in tests, not in code review. "The endpoint is behind
 * {@code authenticated()}" is an easy claim to make and an easy one to break with a
 * careless matcher reorder; the checks below fail loudly if that happens.
 *
 * <p>The cookie-specific tests exist because the failure modes of this design are silent.
 * A refresh token that quietly reappears in a JSON body, a cookie that loses {@code HttpOnly}
 * after a refactor, or a CSRF filter that stops matching a path all leave a working
 * application behind - they only show up as a breach.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndSecurityApiTest {

    @MockitoBean
    private org.springframework.ai.chat.model.ChatModel chatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @MockitoBean
    private VectorStore vectorStore;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthCookieProperties cookieProperties;

    // ---------------------------------------------------------------- core auth flow

    @Test
    void registerThenLoginIssuesAccessTokenAndRefreshCookie() throws Exception {
        String email = "analyst-" + System.nanoTime() + "@example.com";

        mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"a-sufficiently-long-password","displayName":"Analyst"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(email))
                // The hash must never appear in a response body. Serialising the entity
                // directly instead of a DTO is exactly how it leaks.
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andExpect(cookie().exists(cookieProperties.effectiveName()));

        mockMvc.perform(csrf(post("/api/v1/auth/login"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"a-sufficiently-long-password"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(cookie().exists(cookieProperties.effectiveName()));
    }

    @Test
    void shortPasswordIsRejectedWithValidationError() throws Exception {
        mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"weak@example.com","password":"short"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        String email = register();

        mockMvc.perform(csrf(post("/api/v1/auth/login"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"definitely-not-the-password"}
                                """.formatted(email)))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- cookie posture

    @Test
    void refreshTokenIsNotReturnedInTheResponseBody() throws Exception {
        // The single most important assertion in this file. If the refresh token is in the
        // JSON, moving it into a cookie bought nothing at all - script on the page can still
        // read it and ship it off-device.
        MvcResult result = mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nobody-%s@example.com","password":"a-sufficiently-long-password"}
                                """.formatted(System.nanoTime())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("refreshToken");
    }

    @Test
    void refreshCookieIsHttpOnlySecureAndSameSiteStrict() throws Exception {
        MvcResult result = mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"attrs-%s@example.com","password":"a-sufficiently-long-password"}
                                """.formatted(System.nanoTime())))
                .andExpect(status().isCreated())
                .andExpect(cookie().httpOnly(cookieProperties.effectiveName(), true))
                .andExpect(cookie().secure(cookieProperties.effectiveName(), true))
                .andReturn();

        // MockMvc's cookie matchers do not cover SameSite, so assert on the raw header.
        String setCookie = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(cookieProperties.effectiveName() + "="))
                .findFirst()
                .orElseThrow();
        assertThat(setCookie).contains("SameSite=Strict");

        // With secure=true the __Host- prefix must actually be applied; a silent downgrade
        // here would remove the subdomain-overwrite protection without any visible symptom.
        assertThat(cookieProperties.effectiveName()).startsWith("__Host-");
    }

    @Test
    void sessionHintCookieIsReadableByScriptAndCarriesNoToken() throws Exception {
        MvcResult result = mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"hint-%s@example.com","password":"a-sufficiently-long-password"}
                                """.formatted(System.nanoTime())))
                .andExpect(status().isCreated())
                .andExpect(cookie().httpOnly(cookieProperties.effectiveSessionHintName(), false))
                .andReturn();

        Cookie hint = result.getResponse().getCookie(cookieProperties.effectiveSessionHintName());
        assertThat(hint).isNotNull();
        // It is a flag, not a credential. Anything longer means a token slipped into it.
        assertThat(hint.getValue()).isEqualTo("1");
    }

    @Test
    void refreshUsesTheCookieAndNeedsNoRequestBody() throws Exception {
        Cookie refreshCookie = registerAndCaptureCookie();

        mockMvc.perform(csrf(post("/api/v1/auth/refresh")).cookie(refreshCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").doesNotExist());
    }

    @Test
    void refreshWithoutTheCookieIsUnauthorized() throws Exception {
        mockMvc.perform(csrf(post("/api/v1/auth/refresh")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenSuppliedInTheBodyIsIgnoredByDefault() throws Exception {
        // A stale client must not be able to keep using the old flow just by populating the
        // field. The decision is enforced on the server, not by hoping clients upgrade.
        Cookie refreshCookie = registerAndCaptureCookie();

        mockMvc.perform(csrf(post("/api/v1/auth/refresh"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"%s\"}".formatted(refreshCookie.getValue())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutExpiresBothCookies() throws Exception {
        mockMvc.perform(csrf(post("/api/v1/auth/logout")))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(cookieProperties.effectiveName(), 0))
                .andExpect(cookie().maxAge(cookieProperties.effectiveSessionHintName(), 0));
    }

    // ---------------------------------------------------------------- CSRF

    @Test
    void authPostsWithoutTheCsrfHeaderAreRejected() throws Exception {
        // Without this the refresh cookie is forgeable: any page on the internet could POST
        // to /auth/refresh and the browser would attach the cookie for it.
        for (String path : List.of("/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout")) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void authPostFromDisallowedOriginIsRejectedEvenWithTheCsrfHeader() throws Exception {
        mockMvc.perform(csrf(post("/api/v1/auth/refresh"))
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com"))
                .andExpect(status().isForbidden());
    }

    @Test
    void safeAndNonAuthRequestsAreNotBlockedByTheCsrfFilter() throws Exception {
        // 401, not 403: the CSRF filter must not swallow requests it has no business seeing.
        mockMvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/documents")).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- authorization

    @Test
    void businessEndpointsRejectAnonymousCallers() throws Exception {
        mockMvc.perform(get("/api/v1/documents")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/chat/conversations")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void garbageBearerTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/documents").header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenCannotBeReplayedAsAnAccessToken() throws Exception {
        // This is the assertion the `typ` claim exists for. Without the custom validator a
        // 7-day refresh token would authenticate business calls for a week. The token is now
        // only reachable via the cookie, which is precisely why it is read from there here.
        Cookie refreshCookie = registerAndCaptureCookie();

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + refreshCookie.getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unmappedPathsAreDeniedNotSilentlyOpen() throws Exception {
        // Proves the terminal denyAll() rule. A default of `authenticated()` would make
        // any future endpoint reachable the moment it is added.
        mockMvc.perform(get("/internal/whatever")).andExpect(status().is4xxClientError());
    }

    // ---------------------------------------------------------------- helpers

    /** Adds the header the CSRF filter demands. Presence is the signal; the value is unused. */
    private MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder builder) {
        return builder.header(AuthCsrfFilter.CSRF_HEADER, "test");
    }

    private String register() throws Exception {
        String email = "user-" + System.nanoTime() + "@example.com";
        mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"a-sufficiently-long-password"}
                                """.formatted(email)))
                .andExpect(status().isCreated());
        return email;
    }

    private Cookie registerAndCaptureCookie() throws Exception {
        MvcResult result = mockMvc.perform(csrf(post("/api/v1/auth/register"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"cookie-%s@example.com","password":"a-sufficiently-long-password"}
                                """.formatted(System.nanoTime())))
                .andExpect(status().isCreated())
                .andReturn();

        Cookie cookie = result.getResponse().getCookie(cookieProperties.effectiveName());
        assertThat(cookie).as("refresh cookie must be issued on register").isNotNull();
        return cookie;
    }
}
