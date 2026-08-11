package com.surajpillai.reportanalyzer;

import com.surajpillai.reportanalyzer.service.AuthService;
import com.surajpillai.reportanalyzer.service.DocumentIngestionService;
import com.surajpillai.reportanalyzer.service.RagChatService;
import com.surajpillai.reportanalyzer.service.SummarizationService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the application context refreshes and every collaborator resolves.
 *
 * <p>This test exists because the failures that actually bite in a Spring AI codebase are
 * not compile errors. A missing {@code EmbeddingModel} on the classpath, a typo'd
 * {@code @Qualifier} between three {@link ChatClient} beans, or an executor bean that is
 * declared but never wired all compile perfectly and then fail at startup - in production,
 * on a Friday. Catching them in a sub-second unit test is worth the small amount of
 * mocking below.
 *
 * <p>The external services are mocked rather than started. Gemini, Chroma and MySQL are
 * exercised by the Testcontainers integration test instead; mixing the two concerns gives
 * you a slow test that fails for network reasons and teaches you nothing about wiring.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationWiringTest {

    /**
     * Replaces the real Gemini beans. {@code @MockitoBean} is the Boot 3.4+ replacement
     * for the deprecated {@code @MockBean}, which was removed in Boot 4.
     */
    @MockitoBean
    private org.springframework.ai.chat.model.ChatModel chatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @MockitoBean
    private VectorStore vectorStore;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private AuthService authService;

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private SummarizationService summarizationService;

    @Autowired
    private RagChatService ragChatService;

    @Autowired
    @Qualifier("qaChatClient")
    private ChatClient qaChatClient;

    @Autowired
    @Qualifier("mapChatClient")
    private ChatClient mapChatClient;

    @Autowired
    @Qualifier("reduceChatClient")
    private ChatClient reduceChatClient;

    @Test
    void contextLoadsAndAllServicesResolve() {
        assertThat(context).isNotNull();
        assertThat(authService).isNotNull();
        assertThat(ingestionService).isNotNull();
        assertThat(summarizationService).isNotNull();
        assertThat(ragChatService).isNotNull();
    }

    @Test
    void threeDistinctChatClientsAreWired() {
        // Distinctness is the assertion that matters. If the qualifiers silently collapsed
        // onto one bean, the summarisation prompts would leak into Q&A answers.
        assertThat(qaChatClient).isNotSameAs(mapChatClient);
        assertThat(mapChatClient).isNotSameAs(reduceChatClient);
        assertThat(qaChatClient).isNotSameAs(reduceChatClient);
    }

    @Test
    void bothBoundedExecutorsExist() {
        assertThat(context.containsBean("summarizationExecutor")).isTrue();
        assertThat(context.containsBean("ingestionExecutor")).isTrue();
    }
}
