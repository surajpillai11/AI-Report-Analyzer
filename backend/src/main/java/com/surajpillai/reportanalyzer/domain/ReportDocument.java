package com.surajpillai.reportanalyzer.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * Relational record of an uploaded report. The text and embeddings live in ChromaDB;
 * MySQL stays the system of record for ownership, lifecycle and audit.
 *
 * <p>{@code contentHash} is a SHA-256 of the raw bytes and is unique per owner, which
 * makes upload idempotent: re-uploading the same report is a no-op rather than a second
 * round of embedding spend.
 */
@Entity
@Table(
        name = "report_document",
        uniqueConstraints = @UniqueConstraint(name = "uk_document_owner_hash", columnNames = { "owner_id", "content_hash" }),
        indexes = {
                @Index(name = "ix_document_owner", columnList = "owner_id"),
                @Index(name = "ix_document_status", columnList = "status")
        }
)
public class ReportDocument {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    @Column(name = "original_filename", nullable = false, length = 400)
    private String originalFilename;

    @Column(name = "content_type", nullable = false, length = 150)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "content_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String contentHash;

    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DocumentStatus status = DocumentStatus.UPLOADED;

    @Column(name = "chunk_count")
    private Integer chunkCount;

    @Column(name = "character_count")
    private Long characterCount;

    @Lob
    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    /** Optimistic locking: the async pipeline and user-facing writes touch the same row. */
    @Version
    @Column(nullable = false)
    private long version;

    protected ReportDocument() {
    }

    public static ReportDocument create(String ownerId,
                                        String originalFilename,
                                        String contentType,
                                        long sizeBytes,
                                        String contentHash,
                                        String storageKey) {
        ReportDocument doc = new ReportDocument();
        doc.id = UUID.randomUUID().toString();
        doc.ownerId = ownerId;
        doc.originalFilename = originalFilename;
        doc.contentType = contentType;
        doc.sizeBytes = sizeBytes;
        doc.contentHash = contentHash;
        doc.storageKey = storageKey;
        doc.status = DocumentStatus.UPLOADED;
        doc.createdAt = Instant.now();
        doc.updatedAt = doc.createdAt;
        return doc;
    }

    public void markStatus(DocumentStatus next) {
        this.status = next;
        this.updatedAt = Instant.now();
    }

    public void markFailed(String reason) {
        this.status = DocumentStatus.FAILED;
        this.failureReason = reason == null ? "unknown error" : truncate(reason);
        this.updatedAt = Instant.now();
    }

    public void markReady(int chunks, long characters) {
        this.status = DocumentStatus.READY;
        this.chunkCount = chunks;
        this.characterCount = characters;
        this.failureReason = null;
        this.updatedAt = Instant.now();
    }

    private static String truncate(String value) {
        return value.length() <= 4000 ? value : value.substring(0, 4000);
    }

    public String getId() {
        return id;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getContentHash() {
        return contentHash;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public DocumentStatus getStatus() {
        return status;
    }

    public Integer getChunkCount() {
        return chunkCount;
    }

    public Long getCharacterCount() {
        return characterCount;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}
