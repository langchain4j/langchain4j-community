package dev.langchain4j.community.model.reckoning;

import java.time.Duration;

record ReckoningHttpConfig(String baseUrl, String apiKey, Duration timeout) {

    static Builder builder() {
        return new Builder();
    }

    static final class Builder {
        private String baseUrl = "http://localhost:8080";
        private String apiKey;
        private Duration timeout = Duration.ofMinutes(5);

        Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        ReckoningHttpConfig build() {
            return new ReckoningHttpConfig(baseUrl, apiKey, timeout);
        }
    }
}
