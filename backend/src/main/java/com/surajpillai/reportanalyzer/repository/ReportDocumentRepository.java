package com.surajpillai.reportanalyzer.repository;

import com.surajpillai.reportanalyzer.domain.DocumentStatus;
import com.surajpillai.reportanalyzer.domain.ReportDocument;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ReportDocumentRepository extends JpaRepository<ReportDocument, String> {

    /**
     * Always look documents up by (id, ownerId) rather than id alone. This makes an
     * IDOR impossible by construction instead of relying on a service-layer check that
     * someone will eventually forget to add.
     */
    Optional<ReportDocument> findByIdAndOwnerId(String id, String ownerId);

    Optional<ReportDocument> findByOwnerIdAndContentHash(String ownerId, String contentHash);

    Page<ReportDocument> findByOwnerIdOrderByCreatedAtDesc(String ownerId, Pageable pageable);

    List<ReportDocument> findByOwnerIdAndStatus(String ownerId, DocumentStatus status);

    long countByOwnerIdAndStatus(String ownerId, DocumentStatus status);
}
