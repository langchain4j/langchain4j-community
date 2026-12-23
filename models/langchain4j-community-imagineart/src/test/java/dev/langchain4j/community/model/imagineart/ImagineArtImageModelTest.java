package dev.langchain4j.community.model.imagineart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.model.output.Response;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Mocked contract tests: a local stub server plays the ImagineArt API, so no live generation runs.
 */
class ImagineArtImageModelTest {

    private HttpServer server;
    private final List<String> requestPaths = new CopyOnWriteArrayList<>();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startStubServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/image/generate", exchange -> {
            record(exchange);
            respond(exchange, "{\"status\":\"success\",\"data\":{\"id\":\"gen_1\",\"status\":\"pending\"}}");
        });
        server.createContext("/v1/generations/gen_1/status", exchange -> {
            record(exchange);
            respond(
                    exchange,
                    "{\"status\":\"success\",\"data\":{\"id\":\"gen_1\",\"status\":\"completed\","
                            + "\"images\":[{\"url\":\"https://cdn.example.test/gen_1.png\"}]}}");
        });
        server.start();
    }

    @AfterEach
    void stopStubServer() {
        server.stop(0);
    }

    private void record(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        requestPaths.add(exchange.getRequestURI().getPath());
        requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private ImagineArtImageModel model() {
        return ImagineArtImageModel.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .apiKey("test-key")
                .aspectRatio("16:9")
                .pollInterval(Duration.ZERO)
                .build();
    }

    @Test
    void should_submit_poll_and_return_the_completed_image() {
        Response<Image> response = model().generate("A lighthouse at dawn");

        assertThat(response.content().url().toString()).isEqualTo("https://cdn.example.test/gen_1.png");
        assertThat(requestPaths).containsExactly("/v1/image/generate", "/v1/generations/gen_1/status");
        assertThat(requestBodies.get(0))
                .contains("\"model\":\"imagineart-2.0\"")
                .contains("\"prompt\":\"A lighthouse at dawn\"")
                .contains("\"aspect_ratio\":\"16:9\"");
        assertThat(authorizations).containsOnly("Bearer test-key");
    }

    @Test
    void should_require_api_key() {
        assertThatThrownBy(() -> ImagineArtImageModel.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
    }

    @Test
    void edit_should_require_an_image_url() {
        assertThatThrownBy(() -> model().edit(
                        Image.builder().base64Data("aGVsbG8=").mimeType("image/png").build(), "make it night"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("image URLs");
    }
}
