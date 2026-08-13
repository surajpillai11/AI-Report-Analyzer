package com.surajpillai.reportanalyzer.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persisted structured summary of a report.
 *
 * <p>Lists are stored in normalised child tables via {@code @ElementCollection} rather
 * than as a JSON blob. This keeps the schema queryable ("show me every report that
 * flagged a liquidity risk") and avoids coupling the persistence layer to a JSON
 * serialiser - relevant on Boot 4.x, which moved to the Jackson 3 baseline.
 */
@Entity
@Table(name = "document_summary", indexes = @Index(name = "ix_summary_document", columnList = "document_id"))
public class DocumentSummary {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "document_id", length = 36, nullable = false, updatable = false)
    private String documentId;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    @Column(name = "model_name", nullable = false, length = 120)
    private String modelName;

    @Column(name = "headline", length = 500)
    private String headline;

    @Lob
    @Column(name = "executive_summary", nullable = false, columnDefinition = "TEXT")
    private String executiveSummary;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "document_summary_finding", joinColumns = @JoinColumn(name = "summary_id"))
    @OrderColumn(name = "position")
    @Column(name = "finding", length = 1000)
    private List<String> keyFindings = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "document_summary_risk", joinColumns = @JoinColumn(name = "summary_id"))
    @OrderColumn(name = "position")
    @Column(name = "risk", length = 1000)
    private List<String> risks = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "document_summary_action", joinColumns = @JoinColumn(name = "summary_id"))
    @OrderColumn(name = "position")
    @Column(name = "action", length = 1000)
    private List<String> recommendedActions = new ArrayList<>();

    @Column(name = "chunks_considered")
    private Integer chunksConsidered;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected DocumentSummary() {
    }

    public static DocumentSummary create(String documentId,
                                         String ownerId,
                                         String modelName,
                                         String headline,
                                         String executiveSummary,
                                         List<String> keyFindings,
                                         List<String> risks,
                                         List<String> recommendedActions,
                                         int chunksConsidered) {
        DocumentSummary summary = new DocumentSummary();
        summary.id = UUID.randomUUID().toString();
        summary.documentId = documentId;
        summary.ownerId = ownerId;
        summary.modelName = modelName;
        summary.headline = headline;
        summary.executiveSummary = executiveSummary;
        summary.keyFindings = keyFindings == null ? new ArrayList<>() : new ArrayList<>(keyFindings);
        summary.risks = risks == null ? new ArrayList<>() : new ArrayList<>(risks);
        summary.recommendedActions = recommendedActions == null ? new ArrayList<>() : new ArrayList<>(recommendedActions);
        summary.chunksConsidered = chunksConsidered;
        summary.createdAt = Instant.now();
        return summary;
    }

    public String getId() {
        return id;
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getModelName() {
        return modelName;
    }

    public String getHeadline() {
        return headline;
    }

    public String getExecutiveSummary() {
        return executiveSummary;
    }

    public List<String> getKeyFindings() {
        return keyFindings;
    }

    public List<String> getRisks() {
        return risks;
    }

    public List<String> getRecommendedActions() {
        return recommendedActions;
    }

    public Integer getChunksConsidered() {
        return chunksConsidered;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
