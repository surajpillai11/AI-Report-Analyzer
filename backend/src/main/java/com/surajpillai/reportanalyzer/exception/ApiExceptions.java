package com.surajpillai.reportanalyzer.exception;

import org.springframework.http.HttpStatus;

/**
 * Small, explicit exception vocabulary. Each type maps to exactly one HTTP status in
 * {@link GlobalExceptionHandler}, so controllers never build error responses by hand.
 */
public final class ApiExceptions {

    private ApiExceptions() {
    }

    public abstract static class ApiException extends RuntimeException {
        private final HttpStatus status;

        protected ApiException(HttpStatus status, String message) {
            super(message);
            this.status = status;
        }

        protected ApiException(HttpStatus status, String message, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    /** 404 - also used when a resource exists but belongs to somebody else. */
    public static class NotFoundException extends ApiException {
        public NotFoundException(String message) {
            super(HttpStatus.NOT_FOUND, message);
        }
    }

    /** 409 - duplicate email, duplicate upload, illegal state transition. */
    public static class ConflictException extends ApiException {
        public ConflictException(String message) {
            super(HttpStatus.CONFLICT, message);
        }
    }

    /** 400 - semantically invalid request that bean validation cannot express. */
    public static class BadRequestException extends ApiException {
        public BadRequestException(String message) {
            super(HttpStatus.BAD_REQUEST, message);
        }
    }

    /** 415 - MIME type outside the ingestion allow-list. */
    public static class UnsupportedMediaException extends ApiException {
        public UnsupportedMediaException(String message) {
            super(HttpStatus.UNSUPPORTED_MEDIA_TYPE, message);
        }
    }

    /** 401 - bad credentials or an expired/replayed refresh token. */
    public static class UnauthorizedException extends ApiException {
        public UnauthorizedException(String message) {
            super(HttpStatus.UNAUTHORIZED, message);
        }
    }

    /** 429 - local rate limiter tripped. */
    public static class TooManyRequestsException extends ApiException {
        public TooManyRequestsException(String message) {
            super(HttpStatus.TOO_MANY_REQUESTS, message);
        }
    }

    /** 422 - the document is not in a state that can serve the request yet. */
    public static class DocumentNotReadyException extends ApiException {
        public DocumentNotReadyException(String message) {
            super(HttpStatus.UNPROCESSABLE_ENTITY, message);
        }
    }

    /** 502 - the upstream model provider failed or timed out. */
    public static class ModelProviderException extends ApiException {
        public ModelProviderException(String message, Throwable cause) {
            super(HttpStatus.BAD_GATEWAY, message, cause);
        }
    }

    /** 500 - storage or parsing failure inside our own pipeline. */
    public static class IngestionException extends ApiException {
        public IngestionException(String message, Throwable cause) {
            super(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
        }
    }
}
