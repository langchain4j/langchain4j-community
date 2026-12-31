package dev.langchain4j.community.tool.skiptherest;

import static dev.langchain4j.http.client.HttpMethod.GET;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotEmpty;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.net.ssl.SSLException;

/**
 * Low-level client for the public Skip The Rest API at {@code https://skiptherest.com/api}.
 *
 * <p>The API needs no key and no account. It takes 120 requests a minute from one address.
 */
final class SkipTheRestClient {

    static final String DEFAULT_BASE_URL = "https://skiptherest.com/api";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final HttpClient httpClient;
    private final String baseUrl;
    private final Duration timeout;

    SkipTheRestClient(String baseUrl, Duration timeout) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.timeout = ensureNotNull(timeout, "timeout");
        this.httpClient = HttpClientBuilderLoader.loadHttpClientBuilder()
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .build();
    }

    /** Lists the kinds of software that can be searched and compared. */
    JsonNode kinds() {
        return get("/kinds", Map.of());
    }

    /**
     * Finds the tools that fit a need.
     *
     * @param need what the software has to do, with a budget if there is one
     * @param people number of people who will use it, or {@code null} when unknown
     */
    JsonNode find(String need, Integer people) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("words", ensureNotBlank(need, "need").trim());
        putPeople(query, people);
        return get("/find", query);
    }

    /**
     * Reads what one tool costs for a number of people.
     *
     * @param tool the tool's name or the address of its site
     * @param people number of people who will use it
     */
    JsonNode cost(String tool, Integer people) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("tool", ensureNotBlank(tool, "tool").trim());
        putPeople(query, ensureNotNull(people, "people"));
        return get("/cost", query);
    }

    /**
     * Puts two to four tools of one kind beside each other.
     *
     * @param tools the tools' names
     * @param people number of people who will use it, or {@code null} when unknown
     */
    JsonNode compare(List<String> tools, Integer people) {
        ensureNotEmpty(tools, "tools");
        if (tools.size() < 2 || tools.size() > 4) {
            throw new IllegalArgumentException("tools must hold two to four names");
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put(
                "tools",
                tools.stream().map(tool -> ensureNotBlank(tool, "tools").trim()).collect(Collectors.joining(",")));
        putPeople(query, people);
        return get("/compare", query);
    }

    private static void putPeople(Map<String, String> query, Integer people) {
        if (people == null) {
            return;
        }
        if (people < 1) {
            throw new IllegalArgumentException("people must be 1 or more");
        }
        query.put("people", people.toString());
    }

    private JsonNode get(String path, Map<String, String> query) {
        String queryString = query.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.builder()
                .method(GET)
                .url(baseUrl + path + (queryString.isEmpty() ? "" : "?" + queryString))
                .addHeader("Accept", "application/json")
                .addHeader("User-Agent", "langchain4j-community-tool-skip-the-rest")
                .build();
        String body;
        try {
            body = httpClient.execute(request).body();
        } catch (HttpException e) {
            throw new SkipTheRestClientException(e.statusCode(), httpMessage(e), e);
        } catch (RuntimeException e) {
            throw new SkipTheRestClientException(transportMessage(e), e);
        }
        try {
            JsonNode answer = body == null ? null : OBJECT_MAPPER.readTree(body);
            if (answer == null || !answer.isObject()) {
                throw new SkipTheRestClientException("the answer is not a JSON object");
            }
            return answer;
        } catch (JsonProcessingException e) {
            throw new SkipTheRestClientException("the answer is not valid JSON", e);
        }
    }

    /** A 4xx body holds a sentence that tells the model what to change, so it is passed on. */
    private static String httpMessage(HttpException e) {
        String reason = "";
        try {
            JsonNode error = OBJECT_MAPPER.readTree(String.valueOf(e.getMessage()));
            reason = error == null ? "" : error.path("error").asText("");
        } catch (JsonProcessingException ignored) {
            // no JSON in the body: the status alone has to do
        }
        if (e.statusCode() == 429) {
            return "HTTP 429, more than 120 requests in a minute. Retry in a minute";
        }
        return "HTTP " + e.statusCode() + (reason.isBlank() ? "" : ". " + reason);
    }

    private String transportMessage(Throwable error) {
        int depth = 0;
        for (Throwable cause = error; cause != null && depth < 10; cause = cause.getCause(), depth++) {
            if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException) {
                return "no answer within " + timeout.toMillis() + " ms";
            }
            if (cause instanceof UnknownHostException || cause instanceof UnresolvedAddressException) {
                return "unknown host " + URI.create(baseUrl).getHost();
            }
            if (cause instanceof SSLException) {
                return "the TLS connection failed";
            }
            if (cause instanceof ConnectException) {
                return "the connection was refused";
            }
        }
        return "the connection was lost";
    }

    private static String normalizeBaseUrl(String baseUrl) {
        String url = ensureNotBlank(baseUrl, "baseUrl").trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        String scheme = URI.create(url).getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("baseUrl must be an http or https address");
        }
        return url;
    }
}
