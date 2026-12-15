package dev.langchain4j.community.mcp.server.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.community.mcp.server.McpServer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class McpHttpAuthenticatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    private static final String TOOLS_CALL =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"add\",\"arguments\":{\"a\":1,\"b\":2}}}";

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

    @ParameterizedTest
    @ValueSource(strings = {"Bearer ", "Bearer    ", "Basic abc", "abc", ""})
    void should_not_call_validator_without_bearer_token(String authorization) {
        AtomicInteger calls = new AtomicInteger();
        McpHttpAuthenticator authenticator = McpHttpAuthenticator.bearerToken(token -> calls.incrementAndGet() > 0);

        assertThat(authenticator.authenticate(headers(Map.of("Authorization", authorization))))
                .isFalse();
        assertThat(authenticator.authenticate(headers(Map.of()))).isFalse();
        assertThat(calls).hasValue(0);
    }

    @Test
    void should_challenge_with_bearer_scheme() {
        assertThat(bearer.challenge()).isEqualTo("Bearer");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void should_reject_blank_expected_token(String expectedToken) {
        assertThatThrownBy(() -> McpHttpAuthenticator.bearerToken(expectedToken))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expectedToken");
    }

    @Test
    void should_reject_null_token_validator() {
        assertThatThrownBy(() -> McpHttpAuthenticator.bearerToken((Predicate<String>) null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tokenValidator");
    }

    @ParameterizedTest
    @ValueSource(strings = {" %s", "%s\n", "%s "})
    void should_reject_expected_token_with_surrounding_whitespace(String expectedToken) {
        assertThatThrownBy(() -> McpHttpAuthenticator.bearerToken(expectedToken.formatted(token)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whitespace")
                .hasMessageNotContaining(token);
    }

    @Test
    void should_answer_401_with_challenge_when_not_authenticated() {
        Calculator calculator = new Calculator();
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(calculator)), Set.of(), bearer);

        McpHttpHandler.Response response =
                handler.handle("POST", headers(Map.of("Content-Type", "application/json")), TOOLS_CALL);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers()).containsEntry("WWW-Authenticate", "Bearer");
        assertThat(response.body()).isNull();
        assertThat(calculator.calls).hasValue(0);

        McpHttpHandler.Response authenticated = handler.handle(
                "POST",
                headers(Map.of("Content-Type", "application/json", "Authorization", "Bearer " + token)),
                TOOLS_CALL);
        assertThat(authenticated.statusCode()).isEqualTo(200);
        assertThat(calculator.calls).hasValue(1);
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
        AtomicInteger calls = new AtomicInteger();
        McpHttpAuthenticator recording = headers -> calls.incrementAndGet() > 0;
        McpHttpHandler handler = new McpHttpHandler(new McpServer(List.of(new Calculator())), Set.of(), recording);

        McpHttpHandler.Response response = post(handler, Map.of("Origin", "https://evil.example"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(calls).hasValue(0);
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

        final AtomicInteger calls = new AtomicInteger();

        @Tool
        public long add(@P(name = "a") long a, @P(name = "b") long b) {
            calls.incrementAndGet();
            return a + b;
        }
    }
}
