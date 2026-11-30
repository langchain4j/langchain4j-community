package dev.langchain4j.community.model.xinference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.exception.UnsupportedFeatureException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class XinferenceImageModelTest {

    private HttpServer server;
    private final List<byte[]> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestBody().readAllBytes());
            byte[] response = "{\"created\":1,\"data\":[{\"b64_json\":\"aW1hZ2U=\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void should_send_the_bytes_of_an_image_given_as_base64_data() {
        model().edit(base64Image(1, 2, 255), "a cat");

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).containsSequence(new byte[] {1, 2, (byte) 255});
    }

    @Test
    void should_send_the_bytes_of_the_image_and_the_mask_given_as_base64_data() {
        model().edit(base64Image(1, 2, 255), base64Image(128, 0), "a cat");

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0))
                .containsSequence(new byte[] {1, 2, (byte) 255})
                .containsSequence(new byte[] {(byte) 128, 0});
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/cat.png", "http://127.0.0.1/cat.png", "file:///etc/hosts", "cat.png"})
    void should_reject_images_given_by_url(String url) {
        assertThatThrownBy(() -> model().edit(Image.builder().url(url).build(), "a cat"))
                .isExactlyInstanceOf(UnsupportedFeatureException.class)
                .hasMessage(ImageUtils.IMAGE_URL_NOT_SUPPORTED)
                .hasMessageNotContaining(url);
        assertThat(requests).isEmpty();
    }

    @Test
    void should_reject_a_mask_given_by_url() {
        assertThatThrownBy(() -> model().edit(
                                base64Image(1, 2),
                                Image.builder()
                                        .url("https://example.com/mask.png")
                                        .build(),
                                "a cat"))
                .isExactlyInstanceOf(UnsupportedFeatureException.class)
                .hasMessage(ImageUtils.IMAGE_URL_NOT_SUPPORTED);
        assertThat(requests).isEmpty();
    }

    @Test
    void should_reject_an_image_with_neither_base64_data_nor_a_url() {
        assertThatThrownBy(() -> model().edit(Image.builder().build(), "a cat"))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("The image has neither base64 data nor a URL");
        assertThat(requests).isEmpty();
    }

    private XinferenceImageModel model() {
        return XinferenceImageModel.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .modelName("model")
                .maxRetries(1)
                .build();
    }

    private static Image base64Image(int... bytes) {
        byte[] content = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            content[i] = (byte) bytes[i];
        }
        return Image.builder()
                .base64Data(Base64.getEncoder().encodeToString(content))
                .mimeType("image/png")
                .build();
    }
}
