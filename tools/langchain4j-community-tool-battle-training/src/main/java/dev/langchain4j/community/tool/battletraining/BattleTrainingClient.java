package dev.langchain4j.community.tool.battletraining;

import static dev.langchain4j.http.client.HttpMethod.GET;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Low-level client for the public, read-only endpoints of the battle.training API.
 *
 * <p>No account or API key is needed for these reads. The endpoints are documented at
 * https://api.battle.training/llms.txt and the open data is CC BY 4.0.
 */
final class BattleTrainingClient {

    static final int DEFAULT_LIMIT = 10;
    static final int MAX_LIMIT = 100;

    private static final String DEFAULT_BASE_URL = "https://api.battle.training";
    private static final int MAX_RESPONSE_BYTES = 5 * 1024 * 1024;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final HttpClient httpClient;
    private final String baseUrl;

    private BattleTrainingClient(Builder builder) {
        this.baseUrl = normalizeBaseUrl(builder.baseUrl);
        Duration timeout = Objects.requireNonNull(builder.timeout, "timeout must not be null");
        HttpClientBuilder httpClientBuilder = HttpClientBuilderLoader.loadHttpClientBuilder()
                .connectTimeout(timeout)
                .readTimeout(timeout);
        this.httpClient = httpClientBuilder.build();
    }

    /**
     * Creates a new battle.training API client builder.
     *
     * @return a new builder
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Reads the whole public Armor ladder board.
     *
     * @return battle.training API response JSON
     */
    JsonNode getLadder() {
        return get("/api/ladder");
    }

    /**
     * Reads one bot profile: rank, rating, record, versions and recent sets.
     *
     * @param bot bot name
     * @return battle.training API response JSON
     */
    JsonNode getBot(String bot) {
        return get("/api/bots/" + encodePathSegment(normalizeBot(bot)));
    }

    /**
     * Lists recent match sets for one bot.
     *
     * @param bot bot name
     * @param limit result limit from 1 through 100, or {@code null} for 10
     * @return battle.training API response JSON
     */
    JsonNode listMatches(String bot, Integer limit) {
        return get("/api/matches?bot=" + encode(normalizeBot(bot)) + "&limit=" + normalizeLimit(limit));
    }

    /**
     * Reads the arena status: totals plus the ladder top 20.
     *
     * @return battle.training API response JSON
     */
    JsonNode getStatus() {
        return get("/api/status");
    }

    private JsonNode get(String path) {
        HttpRequest request = HttpRequest.builder()
                .url(baseUrl + path)
                .method(GET)
                .addHeader("Accept", "application/json")
                .addHeader("User-Agent", "langchain4j-community-tool-battle-training")
                .build();
        return send(request);
    }

    private JsonNode send(HttpRequest request) {
        try {
            SuccessfulHttpResponse response = httpClient.execute(request);
            String body = response.body();
            if (body == null || body.isBlank()) {
                throw new BattleTrainingClientException("The battle.training API returned an empty response.");
            }
            if (body.getBytes(StandardCharsets.UTF_8).length > MAX_RESPONSE_BYTES) {
                throw new BattleTrainingClientException(
                        "The battle.training API response exceeds the 5 MiB safety limit.");
            }
            return OBJECT_MAPPER.readTree(body);
        } catch (HttpException e) {
            throw new BattleTrainingClientException(e.statusCode(), httpErrorMessage(e.statusCode()), e);
        } catch (JsonProcessingException e) {
            throw new BattleTrainingClientException("The battle.training API returned invalid JSON.", e);
        } catch (BattleTrainingClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BattleTrainingClientException("The battle.training API request failed.", e);
        }
    }

    private static String httpErrorMessage(int statusCode) {
        String guidance =
                switch (statusCode) {
                    case 400 -> "Invalid request. Check the tool arguments.";
                    case 403 -> "The request was refused at the edge. Retry later.";
                    case 404 -> "Requested bot or resource not found. Check the bot name.";
                    case 429 -> "Rate limit exceeded. Retry later.";
                    default -> "Request could not be completed.";
                };
        return "battle.training API request failed: HTTP " + statusCode + ". " + guidance;
    }

    private static int normalizeLimit(Integer limit) {
        int value = limit == null ? DEFAULT_LIMIT : limit;
        if (value < 1 || value > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        return value;
    }

    private static String normalizeBot(String bot) {
        return ensureNotBlank(bot, "bot").trim();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String encodePathSegment(String value) {
        return encode(value).replace("+", "%20");
    }

    private static String normalizeBaseUrl(String baseUrl) {
        String value = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("baseUrl is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("baseUrl must use HTTP or HTTPS");
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("baseUrl must include a host");
        }
        return value;
    }

    /**
     * Builder for {@link BattleTrainingClient}.
     */
    static final class Builder {

        private String baseUrl = DEFAULT_BASE_URL;
        private Duration timeout = Duration.ofSeconds(30);

        private Builder() {}

        /**
         * Sets the API base URL. Defaults to {@code https://api.battle.training}.
         *
         * @param baseUrl API base URL
         * @return this builder
         */
        Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Sets connection and read timeouts.
         *
         * @param timeout connection and read timeout
         * @return this builder
         */
        Builder timeout(Duration timeout) {
            this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
            return this;
        }

        /**
         * Builds the client.
         *
         * @return configured battle.training API client
         */
        BattleTrainingClient build() {
            return new BattleTrainingClient(this);
        }
    }
}
