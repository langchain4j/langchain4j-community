package dev.langchain4j.community.model.xinference;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

import dev.langchain4j.community.model.xinference.client.XinferenceClient;
import dev.langchain4j.community.model.xinference.client.embedding.Embedding;
import dev.langchain4j.community.model.xinference.client.embedding.EmbeddingResponse;
import dev.langchain4j.model.embedding.request.EmbeddingRequest;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class XinferenceEmbeddingCancellationTest {

    private final EmbeddingRequest request =
            EmbeddingRequest.builder().input("hello").build();
    private final CompletableFuture<EmbeddingResponse> first = new CompletableFuture<>();
    private XinferenceEmbeddingModel model;
    private XinferenceClient client;

    @BeforeEach
    void setUp() {
        try (var clients = mockConstruction(XinferenceClient.class)) {
            model = XinferenceEmbeddingModel.builder()
                    .baseUrl("http://localhost")
                    .modelName("test")
                    .maxRetries(1)
                    .build();
            client = clients.constructed().get(0);
        }
    }

    @Test
    void should_skip_scheduled_retry_when_cancelled_during_backoff() throws Exception {
        var retried = new CountDownLatch(1);
        when(client.embeddingsAsync(any())).thenReturn(first).thenAnswer(invocation -> {
            retried.countDown();
            return new CompletableFuture<>();
        });

        var result = model.embedAsync(request);
        first.completeExceptionally(new IOException("disconnected"));
        assertThat(result.cancel(true)).isTrue();

        // Allow the first retry delay (500 ms plus jitter) to elapse.
        assertThat(retried.await(1, SECONDS)).isFalse();
        assertThat(result).isCancelled();
    }

    @Test
    void should_cancel_retry_created_during_cancellation() throws Exception {
        var retry = new CompletableFuture<EmbeddingResponse>();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(client.embeddingsAsync(any())).thenReturn(first).thenAnswer(invocation -> {
            started.countDown();
            release.await(5, SECONDS);
            return retry;
        });

        var result = model.embedAsync(request);
        first.completeExceptionally(new IOException("disconnected"));
        try {
            assertThat(started.await(5, SECONDS)).isTrue();
            assertThat(result.cancel(true)).isTrue();
        } finally {
            release.countDown();
        }
        assertThatThrownBy(() -> retry.get(5, SECONDS)).isInstanceOf(CancellationException.class);
    }

    @Test
    void should_discard_response_when_cancelled_during_conversion() throws Exception {
        when(client.embeddingsAsync(any())).thenReturn(first);
        var response = mock(EmbeddingResponse.class);
        var converting = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(response.getData()).thenAnswer(invocation -> {
            converting.countDown();
            release.await(5, SECONDS);
            return List.of(Embedding.builder().index(0).embedding(List.of(1f)).build());
        });

        var result = model.embedAsync(request);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var delivery = worker.submit(() -> first.complete(response));
            assertThat(converting.await(5, SECONDS)).isTrue();
            assertThat(result.cancel(true)).isTrue();
            release.countDown();
            assertThat(delivery.get(5, SECONDS)).isTrue();
            assertThat(result).isCancelled();
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }
}
