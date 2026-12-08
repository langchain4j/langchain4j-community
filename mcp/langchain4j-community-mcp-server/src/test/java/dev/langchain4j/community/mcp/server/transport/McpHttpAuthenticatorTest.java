package dev.langchain4j.community.mcp.server.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.community.mcp.server.McpServer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class McpHttpAuthenticatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";

    // generated per run, so no credential is hardcoded
    private final String token = UUID.randomUUID().toString();
    private final McpHttpAuthenticator bearer = McpHttpAuthenticator.bearerToken(token);

    @ParameterizedTest
    @ValueSource(strings = {"Bearer %s", "bearer %s", "BEARER %s", "Bearer   %s  "})
    void should_accept_expected_bearer_token(String authorization) {
        assertThat(bearer.authenticate(headers(Map.of("Authorization", authorization.formatted(token)))))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer wrong", "Bearer ", "Bearer", "Basic %s", "%s", "Bearer %sx", ""})
    void should_reject_other_authorization_headers(String authorization) {
        assertThat(bearer.authenticate(headers(Map.of("Authorization", authorization.formatted(token)))))
                .isFalse();
    }

    @Test
    void should_reject_missing_authorization_header() {
        assertThat(bearer.authenticate(headers(Map.of()))).isFalse();
    }

    @Test
    void should_pass_only_the_token_to_the_validator() {
        McpHttpAuthenticator authenticator = McpHttpAuthenticator.bearerToken(Set.of("a", "b")::contains);

        assertThat(authenticator.authenticate(headers(Map.of("Authorization", "Bearer b"))))
                .isTrue();
        assertThat(authenticator.authenticate(headers(Map.of("Authorization", "Bearer c"))))
                .isFalse();
    }

    @Test
    void should_challenge_with_bearer_scheme() {
        assertThat(bearer.challenge()).isEqualTo("Bearer");
    }

    @Test
    void should_reject_blank_expected_token() {
        assertThatThrownBy(() -> McpHttpAuthenticator.bearerToken(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_answer_401_with_challenge_when_not_authenticated() {
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(new Calculator())), Set.of(), bearer);

        McpHttpHandler.Response response = post(handler, Map.of("Authorization", "Bearer wrong"));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers()).containsEntry("WWW-Authenticate", "Bearer");
        assertThat(response.body()).isNull();
    }

    @Test
    void should_serve_authenticated_request() throws Exception {
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(new Calculator())), Set.of(), bearer);

        McpHttpHandler.Response response = post(handler, Map.of("Authorization", "Bearer " + token));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(OBJECT_MAPPER
                        .readTree(response.body())
                        .at("/result/tools/0/name")
                        .asText())
                .isEqualTo("add");
    }

    @Test
    void should_support_custom_authenticator_without_challenge() {
        String apiKey = UUID.randomUUID().toString();
        McpHttpAuthenticator custom = headers -> apiKey.equals(headers.apply("X-API-Key"));
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(new Calculator())), Set.of(), custom);

        McpHttpHandler.Response rejected = post(handler, Map.of());
        assertThat(rejected.statusCode()).isEqualTo(401);
        assertThat(rejected.headers()).doesNotContainKey("WWW-Authenticate");

        assertThat(post(handler, Map.of("x-api-key", apiKey)).statusCode()).isEqualTo(200);
    }

    @Test
    void should_check_origin_before_authentication() {
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(new Calculator())), Set.of(), bearer);

        McpHttpHandler.Response response =
                post(handler, Map.of("Origin", "https://evil.example", "Authorization", "Bearer " + token));

        assertThat(response.statusCode()).isEqualTo(403);
    }

    private static McpHttpHandler.Response post(McpHttpHandler handler, Map<String, String> extra) {
        Map<String, String> headers = new HashMap<>(extra);
        headers.putIfAbsent("Content-Type", "application/json");
        return handler.handle("POST", headers(headers), TOOLS_LIST);
    }

    private static Function<String, String> headers(Map<String, String> headers) {
        return name -> headers.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    static class Calculator {

        @Tool
        public long add(long a, long b) {
            return a + b;
        }
    }
}
