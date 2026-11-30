package dev.langchain4j.community.web.search.octen;

import static dev.langchain4j.community.web.search.octen.OctenJsonUtils.fromJson;
import static dev.langchain4j.community.web.search.octen.OctenJsonUtils.toJson;
import static dev.langchain4j.http.client.HttpMethod.POST;
import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.log.LoggingHttpClient;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

class OctenClient {

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiKey;

    OctenClient(
            HttpClientBuilder httpClientBuilder,
            String baseUrl,
            String apiKey,
            Duration timeout,
            Boolean logRequests,
            Boolean logResponses) {
        HttpClientBuilder builder = getOrDefault(httpClientBuilder, HttpClientBuilderLoader::loadHttpClientBuilder);

        HttpClient client = builder.connectTimeout(timeout).readTimeout(timeout).build();

        boolean logReq = logRequests != null && logRequests;
        boolean logRes = logResponses != null && logResponses;
        this.httpClient = logReq || logRes ? new LoggingHttpClient(client, logReq, logRes) : client;

        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
    }

    OctenSearchResponse search(OctenSearchRequest searchRequest) {
        SuccessfulHttpResponse response = httpClient.execute(toHttpRequest(searchRequest));
        return fromJson(response.body(), OctenSearchResponse.class);
    }

    CompletableFuture<OctenSearchResponse> searchAsync(OctenSearchRequest searchRequest) {
        CompletableFuture<SuccessfulHttpResponse> httpFuture = httpClient.executeAsync(toHttpRequest(searchRequest));
        CompletableFuture<OctenSearchResponse> result =
                httpFuture.thenApply(response -> fromJson(response.body(), OctenSearchResponse.class));
        // cancelling a thenApply stage alone does not cancel its upstream, so link it back to the HTTP call
        propagateCancellation(result, httpFuture);
        return result;
    }

    private HttpRequest toHttpRequest(OctenSearchRequest searchRequest) {
        return HttpRequest.builder()
                .method(POST)
                .url(baseUrl, "search")
                .addHeader("Content-Type", "application/json")
                .addHeader("x-api-key", apiKey)
                .body(toJson(searchRequest))
                .build();
    }
}
