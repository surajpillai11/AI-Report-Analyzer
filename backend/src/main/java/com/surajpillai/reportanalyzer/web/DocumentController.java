package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.dto.DocumentDtos.DocumentResponse;
import com.surajpillai.reportanalyzer.dto.DocumentDtos.UploadAcceptedResponse;
import com.surajpillai.reportanalyzer.dto.PageResponse;
import com.surajpillai.reportanalyzer.security.CurrentUser;
import com.surajpillai.reportanalyzer.service.DocumentIngestionService;
import com.surajpillai.reportanalyzer.service.DocumentQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/documents")
@Tag(name = "Documents")
public class DocumentController {

    private static final int MAX_PAGE_SIZE = 100;

    private final DocumentIngestionService ingestionService;
    private final DocumentQueryService queryService;
    private final AsyncTaskExecutor ingestionExecutor;

    public DocumentController(DocumentIngestionService ingestionService,
                              DocumentQueryService queryService,
                              @Qualifier("ingestionExecutor") AsyncTaskExecutor ingestionExecutor) {
        this.ingestionService = ingestionService;
        this.queryService = queryService;
        this.ingestionExecutor = ingestionExecutor;
    }

    /**
     * Accepts an upload and returns immediately with 202.
     *
     * <p>The pipeline is submitted only after {@code acceptUpload} has committed. Kicking
     * off async work from inside the transaction is a classic race: the worker can start,
     * query for the row, and not find it yet.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a report for ingestion (asynchronous)")
    public ResponseEntity<UploadAcceptedResponse> upload(@RequestPart("file") MultipartFile file) {
        String ownerId = CurrentUser.requireId();
        UploadAcceptedResponse accepted = ingestionService.acceptUpload(ownerId, file);

        if (!accepted.duplicate()) {
            String documentId = accepted.documentId();
            ingestionExecutor.execute(() -> ingestionService.runPipeline(documentId));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(accepted);
    }

    @GetMapping
    @Operation(summary = "List the caller's documents, newest first")
    public PageResponse<DocumentResponse> list(@RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        // Clamping the page size server-side. An unbounded `size` parameter is a free
        // denial-of-service primitive for any client that passes size=1000000.
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return PageResponse.of(queryService.list(CurrentUser.requireId(), pageable));
    }

    @GetMapping("/{documentId}")
    @Operation(summary = "Fetch one document, including its ingestion status")
    public DocumentResponse get(@PathVariable String documentId) {
        return queryService.get(CurrentUser.requireId(), documentId);
    }

    @DeleteMapping("/{documentId}")
    @Operation(summary = "Delete a document, its stored file and all of its embeddings")
    public ResponseEntity<Void> delete(@PathVariable String documentId) {
        ingestionService.delete(CurrentUser.requireId(), documentId);
        return ResponseEntity.noContent().build();
    }
}
