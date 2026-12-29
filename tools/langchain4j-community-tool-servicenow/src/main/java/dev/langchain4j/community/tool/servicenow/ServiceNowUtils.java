package dev.langchain4j.community.tool.servicenow;

import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

final class ServiceNowUtils {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ServiceNowUtils() {}

    static JsonNode readJson(String body) {
        if (body == null || body.isBlank()) {
            return OBJECT_MAPPER.nullNode();
        }
        try {
            return OBJECT_MAPPER.readTree(body);
        } catch (IOException e) {
            throw new ServiceNowClientException("Failed to parse JSON response from ServiceNow", e);
        }
    }

    static URI normalizeBaseUrl(String baseUrl) {
        String trimmed = ensureNotBlank(baseUrl, "baseUrl").trim();
        if (!trimmed.contains("://")) {
            // accept a bare host such as "dev12345.service-now.com"
            trimmed = "https://" + trimmed;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return URI.create(trimmed);
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Table names are restricted to a safe character set so that they can be put into the URL path.
     */
    static String validateTableName(String table) {
        String value = ensureNotBlank(table, "table").trim();
        if (!value.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid ServiceNow table name: " + value);
        }
        return value;
    }

    static String truncate(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        return text.substring(0, limit) + "...";
    }

    /**
     * Reads a field as text. Works with both plain values and {@code {"display_value": ..., "value": ...}} objects.
     */
    static String text(JsonNode record, String field, String defaultValue) {
        if (record == null || record.isNull()) {
            return defaultValue;
        }
        JsonNode node = record.get(field);
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (node.isObject()) {
            JsonNode display = node.get("display_value");
            node = (display != null && !display.isNull()) ? display : node.get("value");
            if (node == null || node.isNull()) {
                return defaultValue;
            }
        }
        String value = node.asText();
        return (value == null || value.isBlank()) ? defaultValue : value;
    }

    /**
     * Converts a Table API record into an ordered map of field name to display value.
     */
    static Map<String, String> toRecord(JsonNode record) {
        Map<String, String> map = new LinkedHashMap<>();
        if (record == null || !record.isObject()) {
            return map;
        }
        Iterator<String> names = record.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            String value = text(record, name, null);
            if (value != null) {
                map.put(name, value);
            }
        }
        return map;
    }

    static String text(Map<String, String> record, String field, String defaultValue) {
        if (record == null) {
            return defaultValue;
        }
        String value = record.get(field);
        return (value == null || value.isBlank()) ? defaultValue : value;
    }

    static String formatError(RuntimeException exception) {
        if (exception instanceof ServiceNowClientException snException) {
            String message = extractErrorMessage(snException.getResponseBody());
            if ((message == null || message.isBlank()) && snException.getStatusCode() <= 0) {
                // client-side failure (parse error, unexpected payload, I/O): no HTTP body to report
                message = snException.getMessage();
            }
            if (message == null || message.isBlank()) {
                message = snException.getStatusCode() > 0
                        ? "ServiceNow API request failed with status " + snException.getStatusCode()
                        : "ServiceNow API request failed";
            }
            return "Error: " + message;
        }
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = "Unexpected error while calling ServiceNow";
        }
        return "Error: " + message;
    }

    /**
     * ServiceNow error payload: {@code {"error": {"message": "...", "detail": "..."}, "status": "failure"}}.
     */
    static String extractErrorMessage(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        try {
            JsonNode error = OBJECT_MAPPER.readTree(responseBody).get("error");
            if (error != null && error.isObject()) {
                String message = text(error, "message", null);
                String detail = text(error, "detail", null);
                if (message != null && detail != null) {
                    return message + " (" + detail + ")";
                }
                return message != null ? message : detail;
            }
        } catch (Exception ignored) {
            // fall through
        }
        return truncate(responseBody, 200);
    }
}
