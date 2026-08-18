package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.ReportDocument;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.repository.ReportDocumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentStatusService {

    private final ReportDocumentRepository documentRepository;

    public DocumentStatusService(ReportDocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updateStatus(String documentId, DocumentStatus status) {
        ReportDocument document = getDocument(documentId);
        document.markStatus(status);
        documentRepository.save(document);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markReady(String documentId, int chunks, long characters) {
        ReportDocument document = getDocument(documentId);
        document.markReady(chunks, characters);
        documentRepository.save(document);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(String documentId, String reason) {
        ReportDocument document = getDocument(documentId);
        document.markFailed(reason);
        documentRepository.save(document);
    }

    private ReportDocument getDocument(String documentId) {
        return documentRepository.findById(documentId)
                .orElseThrow(() ->
                        new ApiExceptions.NotFoundException(
                                "Document not found: " + documentId
                        ));
    }
}