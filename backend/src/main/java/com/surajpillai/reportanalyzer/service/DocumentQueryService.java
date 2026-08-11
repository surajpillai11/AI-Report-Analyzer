package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.dto.DocumentDtos.DocumentResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.ReportDocumentRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side queries for documents.
 *
 * <p>Every finder takes the owner id and pushes it into the {@code WHERE} clause. The
 * alternative - load by primary key, then compare the owner in Java - is the classic
 * IDOR pattern: it works until someone forgets the check on one new endpoint.
 */
@Service
public class DocumentQueryService {

    private final ReportDocumentRepository documentRepository;

    public DocumentQueryService(ReportDocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    @Transactional(readOnly = true)
    public Page<DocumentResponse> list(String ownerId, Pageable pageable) {
        return documentRepository.findByOwnerIdOrderByCreatedAtDesc(ownerId, pageable)
                .map(DocumentResponse::from);
    }

    @Transactional(readOnly = true)
    public DocumentResponse get(String ownerId, String documentId) {
        return documentRepository.findByIdAndOwnerId(documentId, ownerId)
                .map(DocumentResponse::from)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Document not found: " + documentId));
    }
}
