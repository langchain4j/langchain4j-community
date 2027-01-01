package dev.langchain4j.community.web.search.automatio;

import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.log.LoggingHttpClient;
import dev.langchain4j.internal.Json;
import dev.langchain4j.internal.ProviderJson;
import dev.langchain4j.internal.ProviderJsonSpec;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

class AutomatioClient {

    private static final Json.JsonCodec JSON = ProviderJson.codec(ProviderJsonSpec.builder()
            .inclusion(ProviderJsonSpec.Inclusion.NON_NULL)
            .build());

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiKey;

    AutomatioClient(
            HttpClientBuilder httpClientBuilder,
            String baseUrl,
            String apiKey,
            Duration timeout,
            boolean logRequests,
            boolean logResponses) {
        HttpClient client = getOrDefault(httpClientBuilder, HttpClientBuilderLoader::loadHttpClientBuilder)
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .build();
        this.httpClient =
                logRequests || logResponses ? new LoggingHttpClient(client, logRequests, logResponses) : client;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
    }

    AutomatioSearchResponse search(AutomatioSearchRequest request) {
        return parse(httpClient.execute(toHttpRequest(request)));
    }

    CompletableFuture<AutomatioSearchResponse> searchAsync(AutomatioSearchRequest request) {
        CompletableFuture<SuccessfulHttpResponse> call = httpClient.executeAsync(toHttpRequest(request));
        CompletableFuture<AutomatioSearchResponse> response = call.thenApply(AutomatioClient::parse);
        propagateCancellation(response, call);
        return response;
    }

    private HttpRequest toHttpRequest(AutomatioSearchRequest request) {
        return HttpRequest.builder()
                .method(HttpMethod.POST)
                .url(baseUrl, "tools/web_search")
                .addHeader("Content-Type", "application/json")
                .addHeader("Authorization", "Bearer " + apiKey)
                .body(JSON.toJson(request))
                .build();
    }

    private static AutomatioSearchResponse parse(SuccessfulHttpResponse httpResponse) {
        AutomatioSearchResponse response = JSON.fromJson(httpResponse.body(), AutomatioSearchResponse.class);
        if (!response.isSuccess()) {
            throw new IllegalStateException("The Automatio search failed: " + response.getError());
        }
        return response;
    }
}
