package com.surajpillai.reportanalyzer.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Central error translation using RFC 9457 {@link ProblemDetail}.
 *
 * <p>Two rules that matter in production:
 * <ol>
 *   <li><b>Never leak internals.</b> Stack traces, SQL text and provider payloads are
 *       logged, not returned. The client gets a stable machine-readable {@code type} plus
 *       a safe message.</li>
 *   <li><b>Client errors log at WARN, server errors at ERROR.</b> Otherwise a user
 *       uploading a .zip pages your on-call.</li>
 * </ol>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String TYPE_PREFIX = "https://api.report-analyzer.dev/problems/";

    @ExceptionHandler(ApiExceptions.ApiException.class)
    public ProblemDetail handleApiException(ApiExceptions.ApiException ex) {
        if (ex.status().is5xxServerError()) {
            log.error("API error [{}]: {}", ex.status(), ex.getMessage(), ex);
        } else {
            log.warn("API error [{}]: {}", ex.status(), ex.getMessage());
        }
        return problem(ex.status(), ex.getMessage(), slug(ex.getClass().getSimpleName()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(error -> fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage()));

        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Request validation failed", "validation-error");
        problem.setProperty("errors", fieldErrors);
        return problem;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail handleTooLarge(MaxUploadSizeExceededException ex) {
        log.warn("Upload rejected: {}", ex.getMessage());
        return problem(HttpStatus.PAYLOAD_TOO_LARGE,
                "The uploaded file exceeds the configured maximum size",
                "upload-too-large");
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(org.springframework.security.access.AccessDeniedException ex) {
        log.warn("Access denied: {}", ex.getMessage());
        return problem(HttpStatus.FORBIDDEN, "You do not have permission to perform this action", "access-denied");
    }

    /**
     * Catch-all. The message is intentionally generic - the detail goes to the log with
     * the correlation id, not to the caller.
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred. Please retry or contact support.",
                "internal-error");
    }

    private ProblemDetail problem(HttpStatus status, String detail, String type) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_PREFIX + type));
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    private String slug(String simpleName) {
        String base = simpleName.endsWith("Exception")
                ? simpleName.substring(0, simpleName.length() - "Exception".length())
                : simpleName;
        return base.replaceAll("(?<!^)([A-Z])", "-$1").toLowerCase();
    }
}
