package com.surajpillai.reportanalyzer.dto;

import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.ReportDocument;

import java.time.Instant;

public final class DocumentDtos {

    private DocumentDtos() {
    }

    public record DocumentResponse(
            String id,
            String filename,
            String contentType,
            long sizeBytes,
            DocumentStatus status,
            Integer chunkCount,
            Long characterCount,
            String failureReason,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static DocumentResponse from(ReportDocument doc) {
            return new DocumentResponse(
                    doc.getId(),
                    doc.getOriginalFilename(),
                    doc.getContentType(),
                    doc.getSizeBytes(),
                    doc.getStatus(),
                    doc.getChunkCount(),
                    doc.getCharacterCount(),
                    doc.getFailureReason(),
                    doc.getCreatedAt(),
                    doc.getUpdatedAt());
        }
    }

    /** Returned by POST /documents with 202 Accepted - ingestion continues in the background. */
    public record UploadAcceptedResponse(
            String documentId,
            DocumentStatus status,
            boolean duplicate,
            String message
    ) {
    }
}
