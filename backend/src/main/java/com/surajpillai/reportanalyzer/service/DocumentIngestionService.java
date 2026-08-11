package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.config.IngestionProperties;
import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.ReportDocument;
import com.surajpillai.reportanalyzer.dto.DocumentDtos.UploadAcceptedResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.ReportDocumentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Upload validation, persistence and the asynchronous parse → chunk → embed pipeline.
 *
 * <p><b>Why the request returns 202 instead of waiting.</b> Extracting text from a
 * 300-page PDF and embedding several hundred chunks takes tens of seconds to minutes.
 * Doing that inside the HTTP request means a client timeout leaves a half-embedded
 * document with no way to tell, plus a thread held hostage for the duration. The request
 * thread does only what must be atomic - validate, hash, store bytes, insert the row -
 * and hands the rest to a bounded executor with an observable status column.
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private final ReportDocumentRepository documentRepository;
    private final StorageService storageService;
    private final TokenTextSplitter splitter;
    private final VectorStore vectorStore;
    private final IngestionProperties properties;
    private final MeterRegistry meterRegistry;

    public DocumentIngestionService(ReportDocumentRepository documentRepository,
                                    StorageService storageService,
                                    TokenTextSplitter splitter,
                                    VectorStore vectorStore,
                                    IngestionProperties properties,
                                    MeterRegistry meterRegistry) {
        this.documentRepository = documentRepository;
        this.storageService = storageService;
        this.splitter = splitter;
        this.vectorStore = vectorStore;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    // ------------------------------------------------------------------
    // Synchronous phase - runs on the request thread
    // ------------------------------------------------------------------

    @Transactional
    public UploadAcceptedResponse acceptUpload(String ownerId, MultipartFile file) {
        validate(file);

        String documentId;
        String contentHash;
        long size = file.getSize();

        // Hash while streaming so the bytes are read exactly once. Reading the file twice
        // (once to hash, once to store) doubles I/O and is a real cost on large uploads.
        HashedStore result = hashAndStore(ownerId, file);
        contentHash = result.sha256();

        // Idempotency: the same bytes from the same user are not re-embedded. Embedding is
        // the expensive part of this system; deduplicating here is the single highest-value
        // cost control in the pipeline.
        var existing = documentRepository.findByOwnerIdAndContentHash(ownerId, contentHash);
        if (existing.isPresent()) {
            ReportDocument doc = existing.get();
            storageService.delete(result.storageKey());
            return new UploadAcceptedResponse(
                    doc.getId(),
                    doc.getStatus(),
                    true,
                    "This document was already uploaded; returning the existing record.");
        }

        ReportDocument document = ReportDocument.create(
                ownerId,
                sanitizeFilename(file.getOriginalFilename()),
                resolveContentType(file),
                size,
                contentHash,
                result.storageKey());
        documentRepository.save(document);
        documentId = document.getId();

        meterRegistry.counter("reportanalyzer.documents.uploaded").increment();
        log.info("Accepted document {} ({} bytes) for owner {}", documentId, size, ownerId);

        return new UploadAcceptedResponse(
                documentId,
                DocumentStatus.UPLOADED,
                false,
                "Upload accepted. Poll the document endpoint until status is READY.");
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiExceptions.BadRequestException("The uploaded file is empty");
        }
        if (file.getSize() > properties.maxFileSize().toBytes()) {
            throw new ApiExceptions.BadRequestException(
                    "File exceeds the maximum allowed size of " + properties.maxFileSize().toMegabytes() + " MB");
        }
        String contentType = resolveContentType(file);
        if (!properties.allowedContentTypes().contains(contentType)) {
            throw new ApiExceptions.UnsupportedMediaException(
                    "Content type '" + contentType + "' is not supported. Allowed: " + properties.allowedContentTypes());
        }
    }

    private record HashedStore(String sha256, String storageKey) {
    }

    private HashedStore hashAndStore(String ownerId, MultipartFile file) {
        String provisionalId = java.util.UUID.randomUUID().toString();
        try (InputStream raw = file.getInputStream();
             DigestInputStream digestStream = new DigestInputStream(raw, MessageDigest.getInstance("SHA-256"))) {

            String key = storageService.store(
                    ownerId,
                    provisionalId,
                    sanitizeFilename(file.getOriginalFilename()),
                    digestStream);
            return new HashedStore(toHex(digestStream.getMessageDigest().digest()), key);

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable in this JVM", e);
        } catch (IOException e) {
            throw new ApiExceptions.IngestionException("Failed to read the uploaded file", e);
        }
    }

    // ------------------------------------------------------------------
    // Asynchronous phase - runs on the ingestion executor
    // ------------------------------------------------------------------

    /**
     * Parse, chunk, embed.
     *
     * <p>Runs in its own transaction per status transition rather than one long
     * transaction. Holding a MySQL transaction open across minutes of HTTP calls to an
     * embedding API is how connection pools die.
     */
    public void runPipeline(String documentId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        ReportDocument document = documentRepository.findById(documentId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Document not found: " + documentId));

        try {
            updateStatus(documentId, DocumentStatus.EXTRACTING);
            Resource resource = storageService.load(document.getStorageKey());

            // TikaDocumentReader delegates to Apache Tika's standard parser package, which
            // already bundles PDFBox for PDFs and POI for OOXML. Wiring PDFBox and POI
            // directly in addition to Tika is duplicated effort and a version-conflict
            // magnet - let Tika own format detection and parser dispatch.
            List<Document> extracted = new TikaDocumentReader(resource).get();

            if (extracted.isEmpty() || extracted.stream().allMatch(d -> !StringUtils.hasText(d.getText()))) {
                throw new ApiExceptions.IngestionException(
                        "No extractable text found. Scanned or image-only documents require OCR.", null);
            }

            updateStatus(documentId, DocumentStatus.CHUNKING);
            List<Document> chunks = splitter.apply(extracted);
            if (chunks.isEmpty()) {
                throw new ApiExceptions.IngestionException("Chunking produced no usable segments", null);
            }

            AtomicLong characters = new AtomicLong();
            List<Document> enriched = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                Document chunk = chunks.get(i);
                characters.addAndGet(chunk.getText() == null ? 0 : chunk.getText().length());
                enriched.add(withMetadata(chunk, document, i));
            }

            updateStatus(documentId, DocumentStatus.EMBEDDING);
            // Batch the writes. One call per chunk turns 400 chunks into 400 round trips
            // and will hit provider rate limits; one call with 400 chunks can exceed the
            // provider's per-request payload cap. Batching in the middle is the answer.
            int batchSize = properties.embeddingBatchSize();
            for (int start = 0; start < enriched.size(); start += batchSize) {
                int end = Math.min(start + batchSize, enriched.size());
                vectorStore.add(enriched.subList(start, end));
            }

            markReady(documentId, enriched.size(), characters.get());
            meterRegistry.counter("reportanalyzer.documents.ingested", "outcome", "success").increment();
            log.info("Document {} ingested: {} chunks, {} characters", documentId, enriched.size(), characters.get());

        } catch (Exception e) {
            log.error("Ingestion failed for document {}", documentId, e);
            markFailed(documentId, e.getMessage());
            meterRegistry.counter("reportanalyzer.documents.ingested", "outcome", "failure").increment();
        } finally {
            sample.stop(meterRegistry.timer("reportanalyzer.ingestion.duration"));
        }
    }

    /**
     * Attaches the tenant and provenance metadata that retrieval depends on.
     *
     * <p>{@code owner_id} is what makes the vector store multi-tenant safe. Chroma has no
     * concept of a row-level security policy, so if this key is missing the only thing
     * standing between two customers' reports is application code remembering to filter.
     */
    private Document withMetadata(Document chunk, ReportDocument document, int index) {
        Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
        metadata.put(DocumentMetadata.OWNER_ID, document.getOwnerId());
        metadata.put(DocumentMetadata.DOCUMENT_ID, document.getId());
        metadata.put(DocumentMetadata.FILENAME, document.getOriginalFilename());
        metadata.put(DocumentMetadata.CONTENT_TYPE, document.getContentType());
        metadata.put(DocumentMetadata.CHUNK_INDEX, index);
        metadata.put(DocumentMetadata.INGESTED_AT, Instant.now().toString());

        return Document.builder()
                .text(chunk.getText())
                .metadata(metadata)
                .build();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateStatus(String documentId, DocumentStatus status) {
        documentRepository.findById(documentId).ifPresent(doc -> doc.markStatus(status));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markReady(String documentId, int chunks, long characters) {
        documentRepository.findById(documentId).ifPresent(doc -> doc.markReady(chunks, characters));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(String documentId, String reason) {
        documentRepository.findById(documentId).ifPresent(doc -> doc.markFailed(reason));
    }

    // ------------------------------------------------------------------
    // Deletion
    // ------------------------------------------------------------------

    /**
     * Deletes the row, the blob and every embedding.
     *
     * <p>Forgetting the vector-store leg of this is the most common data-retention bug in
     * RAG systems: the document disappears from the UI while its content keeps showing up
     * in answers, which is both confusing and, under GDPR erasure requests, a compliance
     * problem.
     */
    @Transactional
    public void delete(String ownerId, String documentId) {
        ReportDocument document = documentRepository.findByIdAndOwnerId(documentId, ownerId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Document not found: " + documentId));

        try {
            vectorStore.delete(VectorFilters.forDocument(ownerId, documentId));
        } catch (Exception e) {
            // Surfaced rather than swallowed: leaving orphaned vectors behind must not look
            // like a clean delete.
            throw new ApiExceptions.IngestionException(
                    "Failed to remove embeddings for document " + documentId, e);
        }
        storageService.delete(document.getStorageKey());
        documentRepository.delete(document);
        log.info("Deleted document {} for owner {}", documentId, ownerId);
    }

    private String resolveContentType(MultipartFile file) {
        String contentType = file.getContentType();
        return contentType == null ? "application/octet-stream" : contentType.split(";")[0].trim().toLowerCase();
    }

    private String sanitizeFilename(String original) {
        String name = StringUtils.getFilename(original == null ? "upload" : original);
        if (name == null || name.isBlank()) {
            name = "upload";
        }
        name = name.replaceAll("[\\p{Cntrl}/\\\\]", "_");
        return name.length() > 380 ? name.substring(0, 380) : name;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
