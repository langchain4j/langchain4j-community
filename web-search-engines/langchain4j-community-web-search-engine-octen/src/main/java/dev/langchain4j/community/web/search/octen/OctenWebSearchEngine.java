package dev.langchain4j.community.web.search.octen;

import static dev.langchain4j.internal.CompletableFutureUtils.failOnThrow;
import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.isNullOrBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;
import static java.time.Duration.ofSeconds;

import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.internal.UriUtils;
import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchInformationResult;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Represents the Octen Web Search API as a {@code WebSearchEngine}.
 * See more details <a href="https://docs.octen.ai/api-reference/search">here</a>.
 * <br>
 * Each result carries the query-relevant highlight returned by Octen in {@link WebSearchOrganicResult#snippet()}.
 * When {@link Builder#includeFullContent(Boolean)} is set to {@code true}, the full page content also appears in
 * {@link WebSearchOrganicResult#content()}. The publish time of a result, when known, is in the
 * {@code time_published} metadata entry, and the request ID of each search is in the {@code request_id} entry of
 * {@link WebSearchInformationResult#metadata()}.
 * <br>
 * From {@link WebSearchRequest}, the search terms, {@code maxResults} (sent as {@code count}, which Octen accepts
 * between 1 and 100), {@code language} (an ISO 639-1 code supported by Octen, such as {@code "en"}) and {@code safeSearch} are used.
 * {@code geoLocation}, {@code startPage}, {@code startIndex} and {@code additionalParams} are not supported by
 * the Octen Web Search API and are ignored.
 */
public class OctenWebSearchEngine implements WebSearchEngine {

    private static final Logger log = LoggerFactory.getLogger(OctenWebSearchEngine.class);

    private static final String DEFAULT_BASE_URL = "https://api.octen.ai/";
    private static final Duration DEFAULT_TIMEOUT = ofSeconds(30);

    private final OctenClient client;
    private final String resultType;
    private final String timeRange;
    private final List<String> includeDomains;
    private final List<String> excludeDomains;
    private final Boolean includeFullContent;

    private OctenWebSearchEngine(Builder builder) {
        this.client = new OctenClient(
                builder.httpClientBuilder,
                getOrDefault(builder.baseUrl, DEFAULT_BASE_URL),
                checkApiKey(builder.apiKey),
                getOrDefault(builder.timeout, DEFAULT_TIMEOUT),
                builder.logRequests,
                builder.logResponses);
        this.resultType = builder.resultType;
        this.timeRange = builder.timeRange;
        this.includeDomains = builder.includeDomains == null ? null : List.copyOf(builder.includeDomains);
        this.excludeDomains = builder.excludeDomains == null ? null : List.copyOf(builder.excludeDomains);
        this.includeFullContent = builder.includeFullContent;
    }

    private static String checkApiKey(String apiKey) {
        ensureNotBlank(apiKey, "apiKey");
        // The JDK HTTP client echoes an invalid header value in its exception message, so only
        // visible ASCII is accepted; a pasted line break or zero-width space fails here instead.
        if (apiKey.chars().anyMatch(c -> c < 0x21 || c > 0x7e)) {
            throw new IllegalArgumentException("apiKey must contain only visible ASCII characters");
        }
        return apiKey;
    }

    /**
     * Creates a new builder for {@link OctenWebSearchEngine}.
     *
     * @return {@link Builder}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates an {@link OctenWebSearchEngine} with the given API key and default settings.
     *
     * @param apiKey Octen API key
     * @return {@link OctenWebSearchEngine}
     */
    public static OctenWebSearchEngine withApiKey(String apiKey) {
        return builder().apiKey(apiKey).build();
    }

    @Override
    public WebSearchResults search(WebSearchRequest webSearchRequest) {
        return toWebSearchResults(client.search(toOctenRequest(webSearchRequest)));
    }

    /**
     * Non-blocking counterpart of {@link #search(WebSearchRequest)}.
     * Cancelling the returned future aborts the in-flight call (best-effort).
     */
    @Override
    public CompletableFuture<WebSearchResults> searchAsync(WebSearchRequest webSearchRequest) {
        // The WebSearchEngine contract: never throw, report every failure through the future.
        return failOnThrow(() -> {
            CompletableFuture<OctenSearchResponse> searchFuture = client.searchAsync(toOctenRequest(webSearchRequest));
            CompletableFuture<WebSearchResults> result =
                    searchFuture.thenApply(OctenWebSearchEngine::toWebSearchResults);
            propagateCancellation(result, searchFuture);
            return result;
        });
    }

    private OctenSearchRequest toOctenRequest(WebSearchRequest webSearchRequest) {
        ensureNotNull(webSearchRequest, "webSearchRequest");
        return OctenSearchRequest.builder()
                .query(webSearchRequest.searchTerms())
                .count(webSearchRequest.maxResults())
                .language(isNullOrBlank(webSearchRequest.language()) ? null : List.of(webSearchRequest.language()))
                .safesearch(Boolean.FALSE.equals(webSearchRequest.safeSearch()) ? "off" : "strict")
                .resultType(resultType)
                .timeRange(timeRange)
                .includeDomains(includeDomains)
                .excludeDomains(excludeDomains)
                .fullContent(includeFullContent)
                .build();
    }

    static WebSearchResults toWebSearchResults(OctenSearchResponse response) {
        if (response == null) {
            throw new LangChain4jException("Octen search failed: empty response");
        }
        String requestId =
                isNullOrBlank(response.getRequestId()) ? "" : " (request_id: " + response.getRequestId() + ")";
        if (response.getCode() != null && response.getCode() != 0) {
            throw new LangChain4jException("Octen search failed (code " + response.getCode() + "): "
                    + (isNullOrBlank(response.getMsg()) ? "unknown error" : response.getMsg()) + requestId);
        }
        if (response.getData() == null) {
            throw new LangChain4jException("Octen search failed: unexpected response" + requestId);
        }
        List<WebSearchOrganicResult> results = new ArrayList<>();
        if (response.getData() != null && response.getData().getResults() != null) {
            for (OctenSearchResult result : response.getData().getResults()) {
                if (result == null) {
                    continue;
                }
                if (isNullOrBlank(result.getTitle())) {
                    log.debug("Skipping Octen result {}: missing title", forLog(result.getUrl()));
                    continue;
                }
                URI url = toWebUri(result.getUrl());
                if (url == null) {
                    log.debug(
                            "Skipping Octen result {}: not an absolute http(s) URL with a parsable host",
                            forLog(result.getUrl()));
                    continue;
                }
                results.add(WebSearchOrganicResult.from(
                        result.getTitle(),
                        url,
                        result.getHighlight(),
                        blankToNull(result.getFullContent()),
                        metadata(result)));
            }
        }
        Map<String, Object> information = isNullOrBlank(response.getRequestId())
                ? Collections.emptyMap()
                : Map.of("request_id", response.getRequestId());
        return WebSearchResults.from(WebSearchInformationResult.from((long) results.size(), 1, information), results);
    }

    /**
     * Returns the URL as an absolute http(s) URI with a parsed host, or {@code null}. A result whose host Java can't
     * parse (such as a Unicode hostname) is skipped rather than converted: the JDK's IDNA mapping can change the
     * destination (for example {@code faß.example} to {@code fass.example}).
     */
    static URI toWebUri(String raw) {
        URI uri = UriUtils.createUriSafely(raw);
        if (uri == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            return null;
        }
        return isNullOrBlank(uri.getHost()) ? null : uri;
    }

    /**
     * Returns scheme, host and path of the URL for debug logs, dropping user info, query and fragment, which can carry
     * credentials such as signed query strings.
     */
    static String forLog(String raw) {
        URI uri = UriUtils.createUriSafely(raw);
        if (uri == null || isNullOrBlank(uri.getScheme()) || isNullOrBlank(uri.getHost())) {
            return "<URL not logged>";
        }
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                + (uri.getRawPath() == null ? "" : uri.getRawPath());
    }

    private static Map<String, String> metadata(OctenSearchResult result) {
        Map<String, String> metadata = new LinkedHashMap<>();
        if (!isNullOrBlank(result.getTimePublished())) {
            metadata.put("time_published", result.getTimePublished());
        }
        if (!isNullOrBlank(result.getAuthors())) {
            metadata.put("authors", result.getAuthors());
        }
        return metadata;
    }

    private static String blankToNull(String value) {
        return isNullOrBlank(value) ? null : value;
    }

    /**
     * Builder for new instances of {@link OctenWebSearchEngine}.
     */
    public static class Builder {
        private String baseUrl;
        private String apiKey;
        private Duration timeout;
        private String resultType;
        private String timeRange;
        private List<String> includeDomains;
        private List<String> excludeDomains;
        private Boolean includeFullContent;
        private HttpClientBuilder httpClientBuilder;
        private Boolean logRequests;
        private Boolean logResponses;

        Builder() {}

        /**
         * @param baseUrl base URL of the Octen API, defaults to {@code https://api.octen.ai/}
         * @return {@link Builder}
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * @param apiKey Octen API key (required)
         * @return {@link Builder}
         */
        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        /**
         * @param timeout connect and read timeout, defaults to 30 seconds
         * @return {@link Builder}
         */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * @param resultType {@code "standard"} (the default) returns results as requested; {@code "dynamic"} returns
         *                   only relevant results, up to {@code maxResults}
         * @return {@link Builder}
         */
        public Builder resultType(String resultType) {
            this.resultType = resultType;
            return this;
        }

        /**
         * @param timeRange relative time window: {@code "day"}, {@code "week"}, {@code "month"} or {@code "year"}
         * @return {@link Builder}
         */
        public Builder timeRange(String timeRange) {
            this.timeRange = timeRange;
            return this;
        }

        /**
         * @param includeDomains domains to restrict results to, e.g. {@code List.of("github.com")}
         * @return {@link Builder}
         */
        public Builder includeDomains(List<String> includeDomains) {
            this.includeDomains = includeDomains;
            return this;
        }

        /**
         * @param excludeDomains domains to exclude from results
         * @return {@link Builder}
         */
        public Builder excludeDomains(List<String> excludeDomains) {
            this.excludeDomains = excludeDomains;
            return this;
        }

        /**
         * @param includeFullContent whether to return the full page content of each result in
         *                           {@link WebSearchOrganicResult#content()}
         * @return {@link Builder}
         */
        public Builder includeFullContent(Boolean includeFullContent) {
            this.includeFullContent = includeFullContent;
            return this;
        }

        /**
         * @param httpClientBuilder custom {@link HttpClientBuilder}, defaults to the one found on the classpath
         * @return {@link Builder}
         */
        public Builder httpClientBuilder(HttpClientBuilder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        /**
         * @param logRequests whether to log HTTP requests
         * @return {@link Builder}
         */
        public Builder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        /**
         * @param logResponses whether to log HTTP responses
         * @return {@link Builder}
         */
        public Builder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        /**
         * Creates a new instance of {@link OctenWebSearchEngine}.
         *
         * @return the new instance
         */
        public OctenWebSearchEngine build() {
            return new OctenWebSearchEngine(this);
        }

        @Override
        public String toString() {
            return "OctenWebSearchEngine.Builder(baseUrl=" + baseUrl + ", apiKey="
                    + (apiKey == null ? null : "********") + ", timeout=" + timeout + ", resultType=" + resultType
                    + ", timeRange=" + timeRange + ", includeDomains=" + includeDomains + ", excludeDomains="
                    + excludeDomains + ", includeFullContent=" + includeFullContent + ", logRequests=" + logRequests
                    + ", logResponses=" + logResponses + ")";
        }
    }
}
