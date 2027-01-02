package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.community.model.xinference.client.utils.JsonUtil.getObjectMapper;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.embedding.request.EmbeddingRequest;
import dev.langchain4j.model.embedding.response.EmbeddingResponse;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Dispatcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class XinferenceEmbeddingModelTest {

    private static final String RESPONSE = """
            {"model":"test","data":[{"index":0,"embedding":[1,2]},{"index":1,"embedding":[3,4]}],
             "usage":{"prompt_tokens":5,"total_tokens":5}}
            """;

    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final EmbeddingRequest request =
            EmbeddingRequest.builder().inputs("hello", "world").build();
    private HttpServer server;
    private XinferenceEmbeddingModel model;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(workers);
        server.start();
        model = XinferenceEmbeddingModel.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .modelName("test")
                .maxRetries(1)
                .build();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        workers.shutdownNow();
    }

    @Test
    void should_embed_batch_and_preserve_usage() throws Exception {
        var body = new AtomicReference<String>();
        server.createContext("/v1/embeddings", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            respond(exchange, 200, RESPONSE);
        });

        var response = model.embedAsync(request).get(5, SECONDS);

        var payload = getObjectMapper().readTree(body.get());
        assertThat(payload.get("input")).isEqualTo(getObjectMapper().readTree("[\"hello\",\"world\"]"));
        assertThat(payload.get("model").asText()).isEqualTo("test");
        assertThat(response.embeddings()).hasSize(2);
        assertThat(response.embeddings().get(0).vector()).containsExactly(1f, 2f);
        assertThat(response.embeddings().get(1).vector()).containsExactly(3f, 4f);
        assertThat(response.tokenUsage().totalTokenCount()).isEqualTo(5);
        assertThat(response.modelName()).isEqualTo("test");

        var sync = model.embed(request);
        assertThat(response.embeddings()).isEqualTo(sync.embeddings());
        assertThat(response.tokenUsage()).isEqualTo(sync.tokenUsage());
    }

    @Test
    void should_not_retry_invalid_credentials() {
        var attempts = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 401, "invalid API key");
        });

        var result = model.embedAsync(request);
        assertThatThrownBy(() -> result.get(5, SECONDS))
                .hasCauseInstanceOf(AuthenticationException.class)
                .hasRootCauseMessage("invalid API key");
        assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    void should_fail_after_exhausting_retries() {
        var attempts = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 503, "unavailable");
        });

        assertThatThrownBy(() -> model.embedAsync(request).get(5, SECONDS)).hasRootCauseMessage("unavailable");
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void should_retry_with_a_new_call() throws Exception {
        var attempts = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            if (attempts.incrementAndGet() == 1) {
                respond(exchange, 503, "unavailable");
            } else {
                respond(exchange, 200, RESPONSE);
            }
        });

        assertThat(model.embedAsync(request).get(5, SECONDS).embeddings()).hasSize(2);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void should_free_a_slot_on_cancellation_and_match_out_of_order_responses() throws Exception {
        int capacity = new Dispatcher().getMaxRequestsPerHost();
        var received = new CountDownLatch(capacity);
        var release = new CountDownLatch(1);
        server.createContext("/v1/embeddings", exchange -> {
            var payload = getObjectMapper().readTree(exchange.getRequestBody());
            int id = payload.get("input").get(0).asInt();
            if (id < capacity) {
                received.countDown();
                try {
                    if (!release.await(15, SECONDS)) {
                        exchange.close();
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    exchange.close();
                    return;
                }
            }
            respond(exchange, 200, """
                    {"model":"test","data":[{"index":0,"embedding":[%d]}]}
                    """.formatted(id));
        });

        try {
            var pending = new ArrayList<CompletableFuture<EmbeddingResponse>>();
            for (int id = 0; id < capacity; id++) {
                pending.add(model.embedAsync(request(id)));
            }
            assertThat(received.await(5, SECONDS)).isTrue();

            // The queued call can only finish if cancellation reaches the active HTTP call.
            var queued = model.embedAsync(request(capacity));
            assertThat(pending.get(0).cancel(true)).isTrue();
            assertThat(queued.get(5, SECONDS).embeddings().get(0).vector()).containsExactly((float) capacity);

            release.countDown();
            for (int id = 1; id < capacity; id++) {
                var response = pending.get(id).get(5, SECONDS);
                assertThat(response.embeddings().get(0).vector()).containsExactly((float) id);
            }
            assertThat(pending.get(0)).isCancelled();
        } finally {
            release.countDown();
        }
    }

    private static EmbeddingRequest request(int id) {
        return EmbeddingRequest.builder().input(Integer.toString(id)).build();
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        try (exchange) {
            byte[] bytes = json.getBytes(UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
