package dev.langchain4j.community.tool.skiptherest;

/**
 * Raised when a Skip The Rest API request fails.
 */
final class SkipTheRestClientException extends RuntimeException {

    /** HTTP status, or -1 when no HTTP response was received. */
    private final int statusCode;

    SkipTheRestClientException(String message) {
        this(-1, message, null);
    }

    SkipTheRestClientException(String message, Throwable cause) {
        this(-1, message, cause);
    }

    SkipTheRestClientException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    int statusCode() {
        return statusCode;
    }
}
