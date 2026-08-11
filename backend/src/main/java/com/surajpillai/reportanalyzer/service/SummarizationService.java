package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.config.RagProperties;
import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.DocumentSummary;
import com.surajpillai.reportanalyzer.domain.ReportDocument;
import com.surajpillai.reportanalyzer.dto.SummaryDtos.ReportSummaryDraft;
import com.surajpillai.reportanalyzer.dto.SummaryDtos.SummaryResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.DocumentSummaryRepository;
import com.surajpillai.reportanalyzer.repository.ReportDocumentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Whole-document summarisation via map-reduce.
 *
 * <p><b>Why not just paste the document into a 1M-token context window?</b> Because it is
 * the wrong trade on three axes at once. Cost scales linearly with input tokens on every
 * regeneration; quality degrades measurably in the middle of very long contexts
 * ("lost in the middle"); and a single oversized request has no partial-failure story -
 * one 429 loses the whole job. Map-reduce gives bounded per-call cost, parallelism, and
 * retryable units of work.
 *
 * <p><b>Why the reduce stage uses structured output.</b> Asking for markdown and parsing
 * headings with regex breaks the first time the model renders a bullet differently.
 * Binding to a record makes Spring AI generate the schema, instruct the model, and
 * deserialise - so a malformed response is a loud failure, not a silently empty section.
 */
@Service
public class SummarizationService {

    private static final Logger log = LoggerFactory.getLogger(SummarizationService.class);

    private final ChatClient mapChatClient;
    private final ChatClient reduceChatClient;
    private final VectorStore vectorStore;
    private final ReportDocumentRepository documentRepository;
    private final DocumentSummaryRepository summaryRepository;
    private final RagProperties ragProperties;
    private final AsyncTaskExecutor summarizationExecutor;
    private final MeterRegistry meterRegistry;

    public SummarizationService(@Qualifier("mapChatClient") ChatClient mapChatClient,
                                @Qualifier("reduceChatClient") ChatClient reduceChatClient,
                                VectorStore vectorStore,
                                ReportDocumentRepository documentRepository,
                                DocumentSummaryRepository summaryRepository,
                                RagProperties ragProperties,
                                @Qualifier("summarizationExecutor") AsyncTaskExecutor summarizationExecutor,
                                MeterRegistry meterRegistry) {
        this.mapChatClient = mapChatClient;
        this.reduceChatClient = reduceChatClient;
        this.vectorStore = vectorStore;
        this.documentRepository = documentRepository;
        this.summaryRepository = summaryRepository;
        this.ragProperties = ragProperties;
        this.summarizationExecutor = summarizationExecutor;
        this.meterRegistry = meterRegistry;
    }

    @Transactional(readOnly = true)
    public Optional<SummaryResponse> findLatest(String ownerId, String documentId) {
        return summaryRepository.findFirstByDocumentIdAndOwnerIdOrderByCreatedAtDesc(documentId, ownerId)
                .map(SummaryResponse::from);
    }

    /**
     * Generates and persists a summary. Idempotent by default: an existing summary is
     * returned rather than regenerated, because regeneration is the expensive path and
     * users refresh pages.
     */
    @Transactional
    public SummaryResponse summarize(String ownerId, String documentId, boolean force) {
        ReportDocument document = documentRepository.findByIdAndOwnerId(documentId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Document not found: " + documentId));

        if (document.getStatus() != DocumentStatus.READY) {
            throw new ApiExceptions.DocumentNotReadyException(
                    "Document is still " + document.getStatus() + ". Summarisation needs a READY document.");
        }

        if (!force) {
            Optional<DocumentSummary> existing =
                    summaryRepository.findFirstByDocumentIdAndOwnerIdOrderByCreatedAtDesc(documentId, ownerId);
            if (existing.isPresent()) {
                return SummaryResponse.from(existing.get());
            }
        }

        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            List<Document> chunks = loadChunksInOrder(ownerId, documentId);
            if (chunks.isEmpty()) {
                throw new ApiExceptions.DocumentNotReadyException(
                        "No indexed content found for this document. Re-ingest it.");
            }

            List<String> notes = mapStage(chunks);
            ReportSummaryDraft draft = reduceStage(document.getOriginalFilename(), notes);

            DocumentSummary summary = DocumentSummary.create(
                    documentId,
                    ownerId,
                    "gemini",
                    trim(draft.headline(), 500),
                    draft.executiveSummary() == null ? "" : draft.executiveSummary(),
                    capAndTrim(draft.keyFindings()),
                    capAndTrim(draft.risks()),
                    capAndTrim(draft.recommendedActions()),
                    chunks.size());
            summaryRepository.save(summary);

            meterRegistry.counter("reportanalyzer.summaries", "outcome", "success").increment();
            return SummaryResponse.from(summary);

        } catch (ApiExceptions.ApiException e) {
            meterRegistry.counter("reportanalyzer.summaries", "outcome", "failure").increment();
            throw e;
        } catch (Exception e) {
            meterRegistry.counter("reportanalyzer.summaries", "outcome", "failure").increment();
            log.error("Summarisation failed for document {}", documentId, e);
            throw new ApiExceptions.ModelProviderException("Could not generate a summary. Please retry.", e);
        } finally {
            sample.stop(meterRegistry.timer("reportanalyzer.summary.duration"));
        }
    }

    /**
     * Pulls this document's chunks back out of the vector store in original order.
     *
     * <p>Chroma has no "scan by metadata" operation, so this uses a similarity search with
     * the threshold floored and a large top-K, then re-sorts by {@code chunk_index}.
     * Restoring document order matters: a summary built from shuffled chunks reads like it
     * was written by someone who read the report out of sequence, because it was.
     *
     * <p>This is a genuine limitation of Chroma for this access pattern. With pgvector the
     * same operation is a plain indexed {@code SELECT ... WHERE document_id = ? ORDER BY
     * chunk_index}, which is both cheaper and exact.
     */
    private List<Document> loadChunksInOrder(String ownerId, String documentId) {
        SearchRequest request = SearchRequest.builder()
                .query("full document content")
                .topK(ragProperties.summaryMaxChunks())
                .similarityThresholdAll()
                .filterExpression(VectorFilters.forDocument(ownerId, documentId))
                .build();

        return vectorStore.similaritySearch(request).stream()
                .sorted(Comparator.comparingInt(this::chunkIndexOf))
                .toList();
    }

    private int chunkIndexOf(Document document) {
        Object value = document.getMetadata().get(DocumentMetadata.CHUNK_INDEX);
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? Integer.MAX_VALUE : Integer.parseInt(value.toString());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** Map: compress each chunk in parallel on a bounded pool. */
    private List<String> mapStage(List<Document> chunks) {
        List<CompletableFuture<String>> futures = chunks.stream()
                .map(chunk -> CompletableFuture.supplyAsync(
                        () -> mapChatClient.prompt()
                                .user(user -> user
                                        .text("Compress the following excerpt into factual notes:\n\n{excerpt}")
                                        .param("excerpt", chunk.getText()))
                                .call()
                                .content(),
                        summarizationExecutor))
                .toList();

        // join() after collecting all futures - never inside the stream map, which would
        // serialise the whole thing and quietly defeat the parallelism.
        return futures.stream()
                .map(CompletableFuture::join)
                .filter(note -> note != null && !note.isBlank())
                .toList();
    }

    /** Reduce: one structured call over the collected notes. */
    private ReportSummaryDraft reduceStage(String filename, List<String> notes) {
        String joined = notes.stream()
                .map(String::strip)
                .collect(Collectors.joining("\n\n---\n\n"));

        ReportSummaryDraft draft = reduceChatClient.prompt()
                .user(user -> user
                        .text("""
                              Report file name: {filename}

                              Factual notes extracted from the report, in document order:

                              {notes}

                              Produce the executive briefing.
                              """)
                        .param("filename", filename)
                        .param("notes", joined))
                .call()
                .entity(ReportSummaryDraft.class);

        if (draft == null || draft.executiveSummary() == null || draft.executiveSummary().isBlank()) {
            throw new ApiExceptions.ModelProviderException(
                    "The model returned an empty summary", null);
        }
        return draft;
    }

    private List<String> capAndTrim(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(v -> trim(v, 1000))
                .limit(25)
                .toList();
    }

    private String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.length() <= max ? stripped : stripped.substring(0, max);
    }
}
