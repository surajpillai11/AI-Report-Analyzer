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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class DocumentIngestionService {

    private static final Logger log =
            LoggerFactory.getLogger(DocumentIngestionService.class);

    private final ReportDocumentRepository documentRepository;
    private final StorageService storageService;
    private final TokenTextSplitter splitter;
    private final VectorStore vectorStore;
    private final IngestionProperties properties;
    private final MeterRegistry meterRegistry;

    public DocumentIngestionService(
            ReportDocumentRepository documentRepository,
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

    @Transactional
    public UploadAcceptedResponse acceptUpload(
            String ownerId,
            MultipartFile file) {

        validate(file);

        long size = file.getSize();
        HashedStore result = hashAndStore(ownerId, file);
        String contentHash = result.sha256();

        var existing = documentRepository
                .findByOwnerIdAndContentHash(ownerId, contentHash);

        if (existing.isPresent()) {
            ReportDocument document = existing.get();

            storageService.delete(result.storageKey());

            log.info(
                    "Duplicate document detected: documentId={}, ownerId={}",
                    document.getId(),
                    ownerId
            );

            return new UploadAcceptedResponse(
                    document.getId(),
                    document.getStatus(),
                    true,
                    "This document was already uploaded; returning the existing record."
            );
        }

        ReportDocument document = ReportDocument.create(
                ownerId,
                sanitizeFilename(file.getOriginalFilename()),
                resolveContentType(file),
                size,
                contentHash,
                result.storageKey()
        );

        documentRepository.save(document);

        meterRegistry
                .counter("reportanalyzer.documents.uploaded")
                .increment();

        log.info(
                "Document accepted: id={}, ownerId={}, size={} bytes",
                document.getId(),
                ownerId,
                size
        );

        return new UploadAcceptedResponse(
                document.getId(),
                DocumentStatus.UPLOADED,
                false,
                "Upload accepted. Processing will continue asynchronously."
        );
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiExceptions.BadRequestException(
                    "The uploaded file is empty"
            );
        }

        if (file.getSize() > properties.maxFileSize().toBytes()) {
            throw new ApiExceptions.BadRequestException(
                    "File exceeds the maximum allowed size of "
                            + properties.maxFileSize().toMegabytes()
                            + " MB"
            );
        }

        String contentType = resolveContentType(file);

        if (!properties.allowedContentTypes().contains(contentType)) {
            throw new ApiExceptions.UnsupportedMediaException(
                    "Content type '" + contentType
                            + "' is not supported. Allowed: "
                            + properties.allowedContentTypes()
            );
        }
    }

    private record HashedStore(String sha256, String storageKey) {
    }

    private HashedStore hashAndStore(
            String ownerId,
            MultipartFile file) {

        String provisionalId = UUID.randomUUID().toString();

        try (
                InputStream raw = file.getInputStream();
                DigestInputStream digestStream = new DigestInputStream(
                        raw,
                        MessageDigest.getInstance("SHA-256")
                )
        ) {
            String storageKey = storageService.store(
                    ownerId,
                    provisionalId,
                    sanitizeFilename(file.getOriginalFilename()),
                    digestStream
            );

            String hash = toHex(
                    digestStream.getMessageDigest().digest()
            );

            return new HashedStore(hash, storageKey);

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                    "SHA-256 is not available in this JVM",
                    e
            );
        } catch (IOException e) {
            throw new ApiExceptions.IngestionException(
                    "Failed to read the uploaded file",
                    e
            );
        }
    }

    public void runPipeline(String documentId) {
        Timer.Sample sample = Timer.start(meterRegistry);

        try {
            ReportDocument document = documentRepository
                    .findById(documentId)
                    .orElseThrow(() ->
                            new ApiExceptions.NotFoundException(
                                    "Document not found: " + documentId
                            )
                    );

            updateStatus(documentId, DocumentStatus.EXTRACTING);

            Resource resource = storageService.load(
                    document.getStorageKey()
            );

            if (resource == null) {
                throw new ApiExceptions.IngestionException(
                        "Unable to load stored document",
                        null
                );
            }

            log.info(
                    "Extracting document: id={}, filename={}",
                    documentId,
                    document.getOriginalFilename()
            );

            List<Document> extracted =
                    new TikaDocumentReader(resource).get();

            if (extracted.isEmpty()
                    || extracted.stream()
                    .allMatch(d -> !StringUtils.hasText(d.getText()))) {

                throw new ApiExceptions.IngestionException(
                        "No extractable text found. Scanned or image-only documents require OCR.",
                        null
                );
            }

            long extractedCharacters = extracted.stream()
                    .mapToLong(d ->
                            d.getText() == null
                                    ? 0
                                    : d.getText().length()
                    )
                    .sum();

            log.info(
                    "Extraction completed: documentId={}, characters={}",
                    documentId,
                    extractedCharacters
            );

            updateStatus(documentId, DocumentStatus.CHUNKING);

            List<Document> chunks = splitter.apply(extracted);

            if (chunks.isEmpty()) {
                throw new ApiExceptions.IngestionException(
                        "Chunking produced no usable segments",
                        null
                );
            }

            log.info(
                    "Chunking completed: documentId={}, chunks={}",
                    documentId,
                    chunks.size()
            );

            AtomicLong characterCount = new AtomicLong();
            List<Document> enriched = new ArrayList<>(chunks.size());

            for (int i = 0; i < chunks.size(); i++) {
                Document chunk = chunks.get(i);

                if (chunk.getText() != null) {
                    characterCount.addAndGet(
                            chunk.getText().length()
                    );
                }

                enriched.add(
                        withMetadata(chunk, document, i)
                );
            }

            updateStatus(documentId, DocumentStatus.EMBEDDING);

            int batchSize = properties.embeddingBatchSize();

            if (batchSize <= 0) {
                throw new IllegalStateException(
                        "Embedding batch size must be greater than zero"
                );
            }

            int totalBatches =
                    (enriched.size() + batchSize - 1) / batchSize;

            for (int start = 0; start < enriched.size(); start += batchSize) {
                int end = Math.min(
                        start + batchSize,
                        enriched.size()
                );

                int currentBatch =
                        (start / batchSize) + 1;

                log.info(
                        "Embedding documentId={}, batch={}/{}",
                        documentId,
                        currentBatch,
                        totalBatches
                );

                vectorStore.add(
                        enriched.subList(start, end)
                );
            }

            markReady(
                    documentId,
                    enriched.size(),
                    characterCount.get()
            );

            meterRegistry
                    .counter(
                            "reportanalyzer.documents.ingested",
                            "outcome",
                            "success"
                    )
                    .increment();

            log.info(
                    "Document ingestion completed: id={}, chunks={}, characters={}",
                    documentId,
                    enriched.size(),
                    characterCount.get()
            );

        } catch (Exception e) {
            log.error(
                    "Document ingestion failed: id={}",
                    documentId,
                    e
            );

            markFailed(
                    documentId,
                    e.getMessage()
            );

            meterRegistry
                    .counter(
                            "reportanalyzer.documents.ingested",
                            "outcome",
                            "failure"
                    )
                    .increment();

        } finally {
            sample.stop(
                    meterRegistry.timer(
                            "reportanalyzer.ingestion.duration"
                    )
            );
        }
    }

    private Document withMetadata(
            Document chunk,
            ReportDocument document,
            int index) {

        Map<String, Object> metadata =
                new HashMap<>(chunk.getMetadata());

        metadata.put(
                DocumentMetadata.OWNER_ID,
                document.getOwnerId()
        );

        metadata.put(
                DocumentMetadata.DOCUMENT_ID,
                document.getId()
        );

        metadata.put(
                DocumentMetadata.FILENAME,
                document.getOriginalFilename()
        );

        metadata.put(
                DocumentMetadata.CONTENT_TYPE,
                document.getContentType()
        );

        metadata.put(
                DocumentMetadata.CHUNK_INDEX,
                index
        );

        metadata.put(
                DocumentMetadata.INGESTED_AT,
                Instant.now().toString()
        );

        return Document.builder()
                .text(chunk.getText())
                .metadata(metadata)
                .build();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateStatus(
            String documentId,
            DocumentStatus status) {

        documentRepository.findById(documentId)
                .ifPresent(document -> {
                    document.markStatus(status);
                    documentRepository.save(document);

                    log.info(
                            "Document status changed: id={}, status={}",
                            documentId,
                            status
                    );
                });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markReady(
            String documentId,
            int chunks,
            long characters) {

        documentRepository.findById(documentId)
                .ifPresent(document -> {
                    document.markReady(
                            chunks,
                            characters
                    );
                    documentRepository.save(document);

                    log.info(
                            "Document READY: id={}, chunks={}, characters={}",
                            documentId,
                            chunks,
                            characters
                    );
                });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(
            String documentId,
            String reason) {

        documentRepository.findById(documentId)
                .ifPresent(document -> {
                    document.markFailed(reason);
                    documentRepository.save(document);

                    log.error(
                            "Document marked FAILED: id={}, reason={}",
                            documentId,
                            reason
                    );
                });
    }

    @Transactional
    public void delete(
            String ownerId,
            String documentId) {

        ReportDocument document = documentRepository
                .findByIdAndOwnerId(documentId, ownerId)
                .orElseThrow(() ->
                        new ApiExceptions.NotFoundException(
                                "Document not found: " + documentId
                        )
                );

        try {
            vectorStore.delete(
                    VectorFilters.forDocument(
                            ownerId,
                            documentId
                    )
            );
        } catch (Exception e) {
            throw new ApiExceptions.IngestionException(
                    "Failed to remove embeddings for document "
                            + documentId,
                    e
            );
        }

        storageService.delete(
                document.getStorageKey()
        );

        documentRepository.delete(document);

        log.info(
                "Document deleted: id={}, ownerId={}",
                documentId,
                ownerId
        );
    }

    private String resolveContentType(
            MultipartFile file) {

        String contentType = file.getContentType();

        if (contentType == null) {
            return "application/octet-stream";
        }

        return contentType
                .split(";")[0]
                .trim()
                .toLowerCase();
    }

    private String sanitizeFilename(
            String original) {

        String name = StringUtils.getFilename(
                original == null ? "upload" : original
        );

        if (name == null || name.isBlank()) {
            name = "upload";
        }

        name = name.replaceAll(
                "[\\p{Cntrl}/\\\\]",
                "_"
        );

        return name.length() > 380
                ? name.substring(0, 380)
                : name;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb =
                new StringBuilder(bytes.length * 2);

        for (byte b : bytes) {
            sb.append(
                    Character.forDigit(
                            (b >> 4) & 0xF,
                            16
                    )
            );

            sb.append(
                    Character.forDigit(
                            b & 0xF,
                            16
                    )
            );
        }

        return sb.toString();
    }
}