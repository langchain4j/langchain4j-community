package dev.langchain4j.community.tool.battletraining;

/**
 * Raised when a battle.training API request fails.
 */
final class BattleTrainingClientException extends RuntimeException {

    /** HTTP status, or -1 when the request received no HTTP response. */
    private final int statusCode;

    BattleTrainingClientException(String message) {
        this(-1, message, null);
    }

    BattleTrainingClientException(String message, Throwable cause) {
        this(-1, message, cause);
    }

    BattleTrainingClientException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    /**
     * Returns the HTTP status, or {@code -1} when no response was received.
     *
     * @return HTTP status or -1
     */
    int statusCode() {
        return statusCode;
    }
}
