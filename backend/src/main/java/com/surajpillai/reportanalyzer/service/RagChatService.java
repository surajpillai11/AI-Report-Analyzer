package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.config.RagProperties;
import com.surajpillai.reportanalyzer.domain.ChatConversation;
import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.ReportDocument;
import com.surajpillai.reportanalyzer.dto.ChatDtos.ChatResponse;
import com.surajpillai.reportanalyzer.dto.ChatDtos.Citation;
import com.surajpillai.reportanalyzer.dto.ChatDtos.ConversationResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.ChatConversationRepository;
import com.surajpillai.reportanalyzer.repository.ReportDocumentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.preretrieval.query.transformation.RewriteQueryTransformer;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Conversational RAG over the caller's own documents.
 *
 * <p>Pipeline per turn:
 * <pre>
 *   question
 *     -> (optional) rewrite for retrieval
 *     -> vector search, hard-filtered to owner (+ document)
 *     -> augment prompt with retrieved context
 *     -> generate with sliding-window conversation memory
 *     -> return answer + citations
 * </pre>
 *
 * <p><b>Spring AI 2.0 note.</b> {@code QuestionAnswerAdvisor} is not the API to build on
 * here - {@link RetrievalAugmentationAdvisor} from {@code spring-ai-rag} is the modular
 * RAG entry point and is the only one that exposes query transformation, joining and
 * post-processing as replaceable stages.
 */
@Service
public class RagChatService {

    private static final Logger log = LoggerFactory.getLogger(RagChatService.class);
    private static final int EXCERPT_LENGTH = 320;

    private final ChatClient qaChatClient;
    private final ChatClient.Builder chatClientBuilder;
    private final VectorStore vectorStore;
    private final ChatMemory chatMemory;
    private final ChatConversationRepository conversationRepository;
    private final ReportDocumentRepository documentRepository;
    private final RagProperties ragProperties;
    private final MeterRegistry meterRegistry;

    public RagChatService(@Qualifier("qaChatClient") ChatClient qaChatClient,
                          ChatClient.Builder chatClientBuilder,
                          VectorStore vectorStore,
                          ChatMemory chatMemory,
                          ChatConversationRepository conversationRepository,
                          ReportDocumentRepository documentRepository,
                          RagProperties ragProperties,
                          MeterRegistry meterRegistry) {
        this.qaChatClient = qaChatClient;
        this.chatClientBuilder = chatClientBuilder;
        this.vectorStore = vectorStore;
        this.chatMemory = chatMemory;
        this.conversationRepository = conversationRepository;
        this.documentRepository = documentRepository;
        this.ragProperties = ragProperties;
        this.meterRegistry = meterRegistry;
    }

    // ------------------------------------------------------------------
    // Conversations
    // ------------------------------------------------------------------

    @Transactional
    public ConversationResponse createConversation(String ownerId, String documentId, String title) {
        if (StringUtils.hasText(documentId)) {
            requireReadyDocument(ownerId, documentId);
        }
        ChatConversation conversation = ChatConversation.create(ownerId, documentId, title);
        conversationRepository.save(conversation);
        return ConversationResponse.from(conversation);
    }

    @Transactional(readOnly = true)
    public List<ConversationResponse> listConversations(String ownerId) {
        return conversationRepository.findByOwnerIdOrderByLastMessageAtDesc(ownerId).stream()
                .map(ConversationResponse::from)
                .toList();
    }

    @Transactional
    public void deleteConversation(String ownerId, String conversationId) {
        ChatConversation conversation = conversationRepository.findByIdAndOwnerId(conversationId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Conversation not found"));
        // Clear the AI-side memory too, otherwise message history outlives the conversation.
        chatMemory.clear(conversationId);
        conversationRepository.delete(conversation);
    }

    @Transactional(readOnly = true)
    public List<org.springframework.ai.chat.messages.Message> history(String ownerId, String conversationId) {
        conversationRepository.findByIdAndOwnerId(conversationId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Conversation not found"));
        return chatMemory.get(conversationId);
    }

    // ------------------------------------------------------------------
    // Ask
    // ------------------------------------------------------------------

    @Transactional
    public ChatResponse ask(String ownerId, String conversationId, String question) {
        ChatConversation conversation = conversationRepository.findByIdAndOwnerId(conversationId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Conversation not found"));

        Filter.Expression filter = resolveFilter(ownerId, conversation.getDocumentId());
        Timer.Sample sample = Timer.start(meterRegistry);

        try {
            ChatClientResponse response = qaChatClient.prompt()
                    .advisors(retrievalAdvisor(filter), memoryAdvisor())
                    .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .user(question)
                    .call()
                    .chatClientResponse();

            conversation.touch();

            String answer = extractAnswer(response);
            List<Citation> citations = extractCitations(response);
            meterRegistry.counter("reportanalyzer.chat.turns", "outcome", "success").increment();

            return new ChatResponse(
                    conversationId,
                    answer,
                    citations,
                    modelOf(response),
                    promptTokens(response),
                    completionTokens(response));

        } catch (Exception e) {
            meterRegistry.counter("reportanalyzer.chat.turns", "outcome", "failure").increment();
            log.error("Chat turn failed for conversation {}", conversationId, e);
            throw new ApiExceptions.ModelProviderException(
                    "The assistant could not complete this request. Please retry.", e);
        } finally {
            sample.stop(meterRegistry.timer("reportanalyzer.chat.duration"));
        }
    }

    // ------------------------------------------------------------------
    // Advisors
    // ------------------------------------------------------------------

    /**
     * Builds the retrieval advisor for this turn.
     *
     * <p>The filter is passed as a {@code Supplier} that is fixed at construction time for
     * this request. That matters: the advisor is deliberately per-request rather than a
     * singleton bean, because a singleton would need a mutable, thread-shared filter -
     * which under concurrency is a cross-tenant data leak waiting to happen.
     */
    private RetrievalAugmentationAdvisor retrievalAdvisor(Filter.Expression filter) {
        VectorStoreDocumentRetriever retriever = VectorStoreDocumentRetriever.builder()
                .vectorStore(vectorStore)
                .topK(ragProperties.topK())
                .similarityThreshold(ragProperties.similarityThreshold())
                .filterExpression(() -> filter)
                .build();

        RetrievalAugmentationAdvisor.Builder builder = RetrievalAugmentationAdvisor.builder()
                .documentRetriever(retriever)
                .queryAugmenter(ContextualQueryAugmenter.builder()
                        // false = the model is told to decline rather than answer from its own
                        // parametric knowledge when retrieval comes back empty. This is the
                        // difference between "I don't have that" and a confident fabrication.
                        .allowEmptyContext(ragProperties.allowEmptyContext())
                        .build());

        if (ragProperties.queryRewriteEnabled()) {
            // Rewriting pays for itself on conversational follow-ups ("and the previous
            // quarter?") which are near-useless as standalone embedding queries. It costs
            // one extra LLM round trip per turn - measure before enabling on a hot path.
            builder.queryTransformers(RewriteQueryTransformer.builder()
                    .chatClientBuilder(chatClientBuilder.build().mutate())
                    .build());
        }

        return builder.build();
    }

    private MessageChatMemoryAdvisor memoryAdvisor() {
        return MessageChatMemoryAdvisor.builder(chatMemory).build();
    }

    private Filter.Expression resolveFilter(String ownerId, String documentId) {
        if (StringUtils.hasText(documentId)) {
            requireReadyDocument(ownerId, documentId);
            return VectorFilters.forDocument(ownerId, documentId);
        }
        long ready = documentRepository.countByOwnerIdAndStatus(ownerId, DocumentStatus.READY);
        if (ready == 0) {
            throw new ApiExceptions.DocumentNotReadyException(
                    "You have no documents ready for questioning yet. Upload one first.");
        }
        return VectorFilters.forOwner(ownerId);
    }

    private ReportDocument requireReadyDocument(String ownerId, String documentId) {
        ReportDocument document = documentRepository.findByIdAndOwnerId(documentId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Document not found: " + documentId));
        if (document.getStatus() != DocumentStatus.READY) {
            throw new ApiExceptions.DocumentNotReadyException(
                    "Document is still " + document.getStatus() + ". Wait until it is READY.");
        }
        return document;
    }

    // ------------------------------------------------------------------
    // Response mapping
    // ------------------------------------------------------------------

    private String extractAnswer(ChatClientResponse response) {
        if (response.chatResponse() == null || response.chatResponse().getResult() == null) {
            return "";
        }
        return response.chatResponse().getResult().getOutput().getText();
    }

    /**
     * Pulls the retrieved documents back out of the advisor context.
     *
     * <p>{@link RetrievalAugmentationAdvisor#DOCUMENT_CONTEXT} is the documented context
     * key the advisor writes its retrieved documents under, which is what makes
     * user-visible citations possible without re-running the search.
     */
    @SuppressWarnings("unchecked")
    private List<Citation> extractCitations(ChatClientResponse response) {
        Map<String, Object> context = response.context();
        if (context == null) {
            return Collections.emptyList();
        }
        Object raw = context.get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        if (!(raw instanceof List<?> list)) {
            return Collections.emptyList();
        }

        List<Citation> citations = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Document document)) {
                continue;
            }
            Map<String, Object> metadata = document.getMetadata();
            citations.add(new Citation(
                    asString(metadata.get(DocumentMetadata.DOCUMENT_ID)),
                    asString(metadata.get(DocumentMetadata.FILENAME)),
                    asInteger(metadata.get(DocumentMetadata.CHUNK_INDEX)),
                    document.getScore(),
                    excerpt(document.getText())));
        }
        return citations;
    }

    private String excerpt(String text) {
        if (text == null) {
            return "";
        }
        String flattened = text.replaceAll("\\s+", " ").trim();
        return flattened.length() <= EXCERPT_LENGTH ? flattened : flattened.substring(0, EXCERPT_LENGTH) + "...";
    }

    private String modelOf(ChatClientResponse response) {
        ChatResponseMetadata metadata = response.chatResponse() == null ? null : response.chatResponse().getMetadata();
        return metadata == null ? null : metadata.getModel();
    }

    private Integer promptTokens(ChatClientResponse response) {
        ChatResponseMetadata metadata = response.chatResponse() == null ? null : response.chatResponse().getMetadata();
        return (metadata == null || metadata.getUsage() == null) ? null : metadata.getUsage().getPromptTokens();
    }

    private Integer completionTokens(ChatClientResponse response) {
        ChatResponseMetadata metadata = response.chatResponse() == null ? null : response.chatResponse().getMetadata();
        return (metadata == null || metadata.getUsage() == null) ? null : metadata.getUsage().getCompletionTokens();
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private Integer asInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
