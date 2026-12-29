package dev.langchain4j.community.tool.servicenow;

import static dev.langchain4j.http.client.HttpMethod.GET;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Low-level ServiceNow Table API client backed by {@link dev.langchain4j.http.client.HttpClient}.
 * <p>
 * Requests are sent with {@code sysparm_display_value=true} and {@code sysparm_exclude_reference_link=true},
 * so reference and choice fields come back as human-readable strings, which is what an LLM needs.
 */
public final class ServiceNowClient {

    private static final String TABLE_API_PATH = "/api/now/table/";

    private final HttpClient httpClient;
    private final URI baseUri;
    private final Authentication authentication;

    private ServiceNowClient(Builder builder) {
        this.baseUri = ServiceNowUtils.normalizeBaseUrl(builder.baseUrl);
        Duration timeout = ensureNotNull(builder.timeout, "timeout must not be null");
        this.authentication = builder.authentication;
        if (builder.httpClient != null) {
            this.httpClient = builder.httpClient;
        } else {
            HttpClientBuilder httpClientBuilder = HttpClientBuilderLoader.loadHttpClientBuilder()
                    .connectTimeout(timeout)
                    .readTimeout(timeout);
            this.httpClient = httpClientBuilder.build();
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Queries records of a table.
     *
     * @param table        table name, e.g. {@code incident}
     * @param encodedQuery ServiceNow encoded query, e.g. {@code active=true^priority=1}; may be blank
     * @param fields       fields to return; empty means all fields
     * @param limit        max number of records
     * @return records as ordered maps of field name to display value; never {@code null}
     */
    public List<Map<String, String>> queryRecords(String table, String encodedQuery, List<String> fields, int limit) {
        String tableName = ServiceNowUtils.validateTableName(table);
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be greater than 0");
        }
        StringBuilder path = new StringBuilder(TABLE_API_PATH)
                .append(tableName)
                .append("?sysparm_display_value=true&sysparm_exclude_reference_link=true")
                .append("&sysparm_limit=")
                .append(limit);
        if (encodedQuery != null && !encodedQuery.isBlank()) {
            path.append("&sysparm_query=").append(ServiceNowUtils.encode(encodedQuery.trim()));
        }
        if (fields != null && !fields.isEmpty()) {
            path.append("&sysparm_fields=").append(ServiceNowUtils.encode(String.join(",", fields)));
        }
        HttpRequest request = requestBuilder(path.toString()).method(GET).build();
        JsonNode response = send(request);
        JsonNode result = response.get("result");
        if (result == null || !result.isArray()) {
            throw new ServiceNowClientException("Unexpected ServiceNow response: missing 'result' array", null);
        }
        List<Map<String, String>> records = new ArrayList<>(result.size());
        for (JsonNode record : result) {
            records.add(ServiceNowUtils.toRecord(record));
        }
        return records;
    }

    /**
     * Finds a single record by its {@code number} field (e.g. {@code INC0010001}).
     *
     * @return the record as a map of field name to display value, or {@code null} if not found
     */
    public Map<String, String> getRecordByNumber(String table, String number, List<String> fields) {
        String value = ensureNotBlank(number, "number").trim();
        if (!value.matches("[A-Za-z0-9_-]+")) {
            // prevents an LLM-supplied value from smuggling extra encoded-query conditions
            throw new IllegalArgumentException("Invalid record number: " + value);
        }
        List<Map<String, String>> result = queryRecords(table, "number=" + value, fields, 1);
        return result.isEmpty() ? null : result.get(0);
    }

    private HttpRequest.Builder requestBuilder(String pathAndQuery) {
        HttpRequest.Builder builder =
                HttpRequest.builder().url(baseUri + pathAndQuery).addHeader("Accept", "application/json");
        if (authentication != null) {
            authentication.apply(builder);
        }
        return builder;
    }

    private JsonNode send(HttpRequest request) {
        try {
            SuccessfulHttpResponse response = httpClient.execute(request);
            return ServiceNowUtils.readJson(response.body());
        } catch (HttpException e) {
            throw new ServiceNowClientException(e.statusCode(), e.getMessage());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceNowClientException("I/O error while calling ServiceNow API", e);
        }
    }

    /**
     * Authentication strategy applied to outgoing HTTP requests.
     */
    public interface Authentication {

        /**
         * Basic authentication with a ServiceNow user (fine for a PDI; prefer OAuth in production).
         */
        static Authentication basic(String username, String password) {
            return new BasicAuthentication(username, password);
        }

        /**
         * OAuth bearer token, e.g. obtained from a ServiceNow OAuth application registry entry.
         */
        static Authentication bearerToken(String token) {
            return new BearerTokenAuthentication(token);
        }

        void apply(HttpRequest.Builder requestBuilder);
    }

    public static final class Builder {

        private String baseUrl;
        private Authentication authentication;
        private Duration timeout = Duration.ofSeconds(30);
        private HttpClient httpClient;

        private Builder() {}

        /**
         * Sets instance URL, e.g. {@code https://dev12345.service-now.com}.
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder authentication(Authentication authentication) {
            this.authentication = authentication;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
            return this;
        }

        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
            return this;
        }

        public ServiceNowClient build() {
            return new ServiceNowClient(this);
        }
    }

    private static final class BasicAuthentication implements Authentication {
        private final String headerValue;

        private BasicAuthentication(String username, String password) {
            String user = ensureNotBlank(username, "username");
            String pass = ensureNotBlank(password, "password");
            String encoded = Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
            this.headerValue = "Basic " + encoded;
        }

        @Override
        public void apply(HttpRequest.Builder requestBuilder) {
            requestBuilder.addHeader("Authorization", headerValue);
        }
    }

    private static final class BearerTokenAuthentication implements Authentication {
        private final String headerValue;

        private BearerTokenAuthentication(String token) {
            this.headerValue = "Bearer " + ensureNotBlank(token, "token");
        }

        @Override
        public void apply(HttpRequest.Builder requestBuilder) {
            requestBuilder.addHeader("Authorization", headerValue);
        }
    }
}
