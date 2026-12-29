package dev.langchain4j.community.tool.servicenow;

/**
 * Exception thrown for non-2xx ServiceNow responses or client errors.
 */
public final class ServiceNowClientException extends RuntimeException {

    private final int statusCode;
    private final String responseBody;

    public ServiceNowClientException(int statusCode, String responseBody) {
        super("ServiceNow API request failed with status " + statusCode);
        this.statusCode = statusCode;
        this.responseBody = responseBody;
    }

    public ServiceNowClientException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = -1;
        this.responseBody = null;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getResponseBody() {
        return responseBody;
    }
}
