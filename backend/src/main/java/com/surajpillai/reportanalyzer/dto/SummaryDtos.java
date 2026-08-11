package com.surajpillai.reportanalyzer.dto;

import com.surajpillai.reportanalyzer.domain.DocumentSummary;

import java.time.Instant;
import java.util.List;

public final class SummaryDtos {

    private SummaryDtos() {
    }

    /**
     * Structured-output target for the reduce stage of summarisation.
     *
     * <p>Handing Spring AI a record and calling {@code .entity(ReportSummaryDraft.class)}
     * makes it derive a JSON schema, instruct the model, and bind the response. That is
     * far more reliable than prompting for markdown and parsing it with regex - which is
     * the single most common source of flaky RAG output in production.
     */
    public record ReportSummaryDraft(
            String headline,
            String executiveSummary,
            List<String> keyFindings,
            List<String> risks,
            List<String> recommendedActions
    ) {
    }

    public record SummaryResponse(
            String id,
            String documentId,
            String model,
            String headline,
            String executiveSummary,
            List<String> keyFindings,
            List<String> risks,
            List<String> recommendedActions,
            Integer chunksConsidered,
            Instant createdAt
    ) {
        public static SummaryResponse from(DocumentSummary summary) {
            return new SummaryResponse(
                    summary.getId(),
                    summary.getDocumentId(),
                    summary.getModelName(),
                    summary.getHeadline(),
                    summary.getExecutiveSummary(),
                    summary.getKeyFindings(),
                    summary.getRisks(),
                    summary.getRecommendedActions(),
                    summary.getChunksConsidered(),
                    summary.getCreatedAt());
        }
    }
}
