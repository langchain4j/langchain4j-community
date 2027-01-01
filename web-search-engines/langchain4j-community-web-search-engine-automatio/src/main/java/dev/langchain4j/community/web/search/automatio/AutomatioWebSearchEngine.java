package dev.langchain4j.community.web.search.automatio;

import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.isNullOrBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link WebSearchEngine} on the web search of the <a href="https://automatio.ai/api-docs">Automatio API</a>.
 * <p>
 * Results have a title, a URL and a short preview as the snippet. {@link WebSearchOrganicResult#content()} is
 * {@code null}, because the search does not return the text of the pages. The {@code date} metadata entry is set
 * when the search knows the date of a page.
 * <p>
 * {@link WebSearchRequest#geoLocation()} takes a two-letter country code and {@link WebSearchRequest#language()} a
 * two-letter language code. The API has no page size, so {@link WebSearchRequest#maxResults()} shortens the list it
 * returned.
 */
public class AutomatioWebSearchEngine implements WebSearchEngine {

    private static final Logger log = LoggerFactory.getLogger(AutomatioWebSearchEngine.class);

    private static final String DEFAULT_BASE_URL = "https://automatio.ai/api/v1/";
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    private final AutomatioClient client;

    private AutomatioWebSearchEngine(Builder builder) {
        this.client = new AutomatioClient(
                builder.httpClientBuilder,
                getOrDefault(builder.baseUrl, DEFAULT_BASE_URL),
                ensureNotBlank(builder.apiKey, "apiKey"),
                getOrDefault(builder.timeout, DEFAULT_TIMEOUT),
                getOrDefault(builder.logRequests, false),
                getOrDefault(builder.logResponses, false));
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates an engine with the given API key and default settings.
     *
     * @param apiKey an Automatio API key, made at https://automatio.ai/integrations?tab=api-keys
     */
    public static AutomatioWebSearchEngine withApiKey(String apiKey) {
        return builder().apiKey(apiKey).build();
    }

    @Override
    public WebSearchResults search(WebSearchRequest request) {
        return toResults(client.search(toSearchRequest(request)), request.maxResults());
    }

    /**
     * Non-blocking counterpart of {@link #search(WebSearchRequest)}. Cancelling the future stops the HTTP call.
     */
    @Override
    public CompletableFuture<WebSearchResults> searchAsync(WebSearchRequest request) {
        CompletableFuture<AutomatioSearchResponse> response = client.searchAsync(toSearchRequest(request));
        CompletableFuture<WebSearchResults> results =
                response.thenApply(found -> toResults(found, request.maxResults()));
        propagateCancellation(results, response);
        return results;
    }

    private static AutomatioSearchRequest toSearchRequest(WebSearchRequest request) {
        if (request.maxResults() != null && request.maxResults() < 1) {
            throw new IllegalArgumentException("maxResults must be at least 1, but is: " + request.maxResults());
        }
        return new AutomatioSearchRequest(
                request.searchTerms(),
                isNullOrBlank(request.geoLocation()) ? null : request.geoLocation(),
                isNullOrBlank(request.language()) ? null : request.language());
    }

    private static WebSearchResults toResults(AutomatioSearchResponse response, Integer maxResults) {
        List<WebSearchOrganicResult> results = new ArrayList<>();
        for (AutomatioSearchResponse.Result result : response.results()) {
            if (maxResults != null && results.size() == maxResults) {
                break;
            }
            URI url = UriUtils.createUriSafely(result.getUrl());
            if (url == null || isNullOrBlank(result.getTitle())) {
                log.debug(
                        "Skipping Automatio result {}: {}",
                        result.getUrl(),
                        url == null ? "missing or unreadable URL" : "missing title");
                continue;
            }
            Map<String, String> metadata =
                    isNullOrBlank(result.getDate()) ? Map.of() : Map.of("date", result.getDate());
            results.add(WebSearchOrganicResult.from(result.getTitle(), url, result.getDescription(), null, metadata));
        }
        return WebSearchResults.from(WebSearchInformationResult.from((long) results.size()), results);
    }

    public static class Builder {

        private String baseUrl;
        private String apiKey;
        private Duration timeout;
        private HttpClientBuilder httpClientBuilder;
        private Boolean logRequests;
        private Boolean logResponses;

        Builder() {}

        /**
         * @param baseUrl defaults to {@code https://automatio.ai/api/v1/}
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * @param apiKey an Automatio API key, required
         */
        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        /**
         * @param timeout connect and read timeout, defaults to 60 seconds
         */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * @param httpClientBuilder defaults to the {@link HttpClientBuilder} found on the classpath
         */
        public Builder httpClientBuilder(HttpClientBuilder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        public Builder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public Builder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public AutomatioWebSearchEngine build() {
            return new AutomatioWebSearchEngine(this);
        }
    }
}
