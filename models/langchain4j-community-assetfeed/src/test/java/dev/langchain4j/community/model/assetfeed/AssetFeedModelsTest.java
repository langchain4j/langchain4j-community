package dev.langchain4j.community.model.assetfeed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.model.embedding.request.EmbeddingInputType;
import dev.langchain4j.model.embedding.request.EmbeddingRequestParameters;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Unit tests against a local mock HTTP server; no real AssetFeed call is made. */
class AssetFeedModelsTest {

    private HttpServer server;
    private String baseUrl;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile String responseBody;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/models/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AssetFeedScoringModel scoring() {
        return AssetFeedScoringModel.builder()
                .apiKey("test-key")
                .baseUrl(baseUrl)
                .build();
    }

    private AssetFeedEmbeddingModel.Builder embedding() {
        return AssetFeedEmbeddingModel.builder().apiKey("test-key").baseUrl(baseUrl);
    }

    @Test
    void scoring_should_send_cohere_style_request_and_map_scores_by_index() {
        responseBody = "{\"model\":\"assetfeed/assetfeed-rerank-v1\",\"results\":["
                + "{\"index\":1,\"relevance_score\":0.9},{\"index\":0,\"relevance_score\":0.1}]}";

        var response = scoring().scoreAll(List.of(TextSegment.from("a"), TextSegment.from("b")), "q");

        assertThat(response.content()).containsExactly(0.1, 0.9);
        assertThat(paths).containsExactly("/api/v1/models/rerank");
        assertThat(authorization.get()).isEqualTo("Bearer test-key");
        assertThat(bodies.get(0))
                .contains("\"model\":\"assetfeed/assetfeed-rerank-v1\"")
                .contains("\"query\":\"q\"")
                .contains("\"documents\":[\"a\",\"b\"]")
                .doesNotContain("top_n");
    }

    @Test
    void scoring_should_fail_on_incomplete_results() {
        responseBody = "{\"results\":[{\"index\":0,\"relevance_score\":0.5}]}";

        assertThatThrownBy(() -> scoring().scoreAll(List.of(TextSegment.from("a"), TextSegment.from("b")), "q"))
                .isInstanceOf(InternalServerException.class);
    }

    @Test
    void scoring_should_reject_more_than_100_documents_without_calling_the_api() {
        List<TextSegment> segments = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            segments.add(TextSegment.from("d" + i));
        }

        assertThatThrownBy(() -> scoring().scoreAll(segments, "q")).isInstanceOf(IllegalArgumentException.class);
        assertThat(paths).isEmpty();
    }

    @Test
    void embedding_should_send_openai_style_request_with_dimensions_and_input_type() {
        responseBody = "{\"model\":\"assetfeed/assetfeed-embed-v1\",\"data\":["
                + "{\"index\":1,\"embedding\":[3.0,4.0]},{\"index\":0,\"embedding\":[1.0,2.0]}],"
                + "\"usage\":{\"prompt_tokens\":5,\"total_tokens\":5}}";

        var model =
                embedding().dimensions(256).inputType(EmbeddingInputType.QUERY).build();
        var response = model.embedAll(List.of(TextSegment.from("a"), TextSegment.from("b")));

        assertThat(response.content()).hasSize(2);
        assertThat(response.content().get(0).vector()).containsExactly(1.0f, 2.0f);
        assertThat(response.content().get(1).vector()).containsExactly(3.0f, 4.0f);
        assertThat(response.tokenUsage().totalTokenCount()).isEqualTo(5);
        assertThat(paths).containsExactly("/api/v1/models/embeddings");
        assertThat(bodies.get(0))
                .contains("\"model\":\"assetfeed/assetfeed-embed-v1\"")
                .contains("\"input\":[\"a\",\"b\"]")
                .contains("\"dimensions\":256")
                .contains("\"input_type\":\"query\"");
    }

    @Test
    void embedding_should_use_per_call_input_type_and_omit_unset_fields() {
        responseBody = "{\"data\":[{\"index\":0,\"embedding\":[1.0]}]}";

        var request = dev.langchain4j.model.embedding.request.EmbeddingRequest.builder()
                .inputs(List.of(dev.langchain4j.model.embedding.request.EmbeddingInput.from("a")))
                .parameters(EmbeddingRequestParameters.builder()
                        .inputType(EmbeddingInputType.DOCUMENT)
                        .build())
                .build();
        embedding().build().embed(request);

        assertThat(bodies.get(0)).contains("\"input_type\":\"document\"").doesNotContain("dimensions");
    }

    @Test
    void embedding_should_split_batches_of_64() {
        responseBody = "{\"data\":[]}";
        List<TextSegment> segments = new ArrayList<>();
        for (int i = 0; i < 65; i++) {
            segments.add(TextSegment.from("t" + i));
        }

        // the mock returns no data, so the call fails after the first request; one request proves the cap of 64
        assertThatThrownBy(() -> embedding().build().embedAll(segments)).isInstanceOf(InternalServerException.class);
        assertThat(bodies).hasSize(1);
        assertThat(bodies.get(0).split("\"t\\d+\"", -1)).hasSize(65);
    }

    @Test
    void should_require_api_key() {
        assertThatThrownBy(() -> AssetFeedScoringModel.builder().build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AssetFeedEmbeddingModel.builder().build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void embedding_dimension_should_default_to_1024() {
        assertThat(embedding().build().dimension()).isEqualTo(1024);
        assertThat(embedding().dimensions(512).build().dimension()).isEqualTo(512);
    }
}
