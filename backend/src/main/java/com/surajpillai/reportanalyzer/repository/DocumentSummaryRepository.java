package com.surajpillai.reportanalyzer.repository;

import com.surajpillai.reportanalyzer.domain.DocumentSummary;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DocumentSummaryRepository extends JpaRepository<DocumentSummary, String> {

    Optional<DocumentSummary> findFirstByDocumentIdAndOwnerIdOrderByCreatedAtDesc(String documentId, String ownerId);

    void deleteByDocumentId(String documentId);
}
