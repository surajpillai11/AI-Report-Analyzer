package com.surajpillai.reportanalyzer;

import com.surajpillai.reportanalyzer.config.AuthCookieProperties;
import com.surajpillai.reportanalyzer.web.AuthCsrfFilter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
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
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndSecurityApiTest {

    @MockBean
    private ChatModel chatModel;

    @MockBean
    private EmbeddingModel embeddingModel;

    @MockBean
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

        String setCookie = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(cookieProperties.effectiveName() + "="))
                .findFirst()
                .orElseThrow();
        assertThat(setCookie).contains("SameSite=Strict");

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
        Cookie refreshCookie = registerAndCaptureCookie();

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + refreshCookie.getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unmappedPathsAreDeniedNotSilentlyOpen() throws Exception {
        mockMvc.perform(get("/internal/whatever")).andExpect(status().is4xxClientError());
    }

    // ---------------------------------------------------------------- helpers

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