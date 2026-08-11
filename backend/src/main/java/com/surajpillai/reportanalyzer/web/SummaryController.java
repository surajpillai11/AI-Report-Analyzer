package com.surajpillai.reportanalyzer.web;

import com.surajpillai.reportanalyzer.dto.SummaryDtos.SummaryResponse;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import com.surajpillai.reportanalyzer.security.CurrentUser;
import com.surajpillai.reportanalyzer.service.SummarizationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/documents/{documentId}/summary")
@Tag(name = "Summarisation")
public class SummaryController {

    private final SummarizationService summarizationService;

    public SummaryController(SummarizationService summarizationService) {
        this.summarizationService = summarizationService;
    }

    @GetMapping
    @Operation(summary = "Return the latest stored summary without invoking the model")
    public SummaryResponse latest(@PathVariable String documentId) {
        return summarizationService.findLatest(CurrentUser.requireId(), documentId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException(
                        "No summary has been generated for this document yet"));
    }

    /**
     * Generates a summary. {@code force=true} regenerates even when one exists.
     *
     * <p>This is a POST rather than a GET precisely because it is expensive and not
     * cacheable. Putting model invocation behind GET invites browsers, prefetchers and
     * retry-happy proxies to spend the user's token budget for them.
     */
    @PostMapping
    @Operation(summary = "Generate (or regenerate) the executive summary via map-reduce")
    public SummaryResponse generate(@PathVariable String documentId,
                                    @RequestParam(defaultValue = "false") boolean force) {
        return summarizationService.summarize(CurrentUser.requireId(), documentId, force);
    }
}
