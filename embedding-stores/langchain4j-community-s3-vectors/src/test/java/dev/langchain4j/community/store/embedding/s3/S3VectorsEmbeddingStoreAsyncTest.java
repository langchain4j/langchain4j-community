package dev.langchain4j.community.store.embedding.s3;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.exception.AsyncNotSupportedException;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3vectors.S3VectorsAsyncClient;
import software.amazon.awssdk.services.s3vectors.S3VectorsAsyncClientBuilder;
import software.amazon.awssdk.services.s3vectors.S3VectorsClient;
import software.amazon.awssdk.services.s3vectors.model.NotFoundException;
import software.amazon.awssdk.services.s3vectors.model.QueryOutputVector;
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsRequest;
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsResponse;

class S3VectorsEmbeddingStoreAsyncTest {

    private static final EmbeddingSearchRequest REQUEST = EmbeddingSearchRequest.builder()
            .queryEmbedding(Embedding.from(new float[] {1, 0}))
            .build();

    private final S3VectorsClient sync = mock(S3VectorsClient.class);
    private final S3VectorsAsyncClient async = mock(S3VectorsAsyncClient.class);

    private static S3VectorsEmbeddingStore.Builder builder() {
        return S3VectorsEmbeddingStore.builder().vectorBucketName("bucket").indexName("index");
    }

    private S3VectorsEmbeddingStore store() {
        return builder()
                .s3VectorsClient(sync)
                .s3VectorsAsyncClient(async)
                .textMetadataKey("content")
                .build();
    }

    @Test
    @Timeout(10)
    void should_return_immediately_and_preserve_query_and_result_mapping() throws Exception {
        var pending = new CompletableFuture<QueryVectorsResponse>();
        when(async.queryVectors(any(QueryVectorsRequest.class))).thenReturn(pending);
        var store = store();

        var request = EmbeddingSearchRequest.builder()
                .queryEmbedding(REQUEST.queryEmbedding())
                .maxResults(150)
                .filter(new IsEqualTo("genre", "scifi"))
                .minScore(0.7)
                .build();
        var result = store.searchAsync(request);

        assertThat(result).isNotDone();
        verifyNoInteractions(sync);
        var captor = ArgumentCaptor.forClass(QueryVectorsRequest.class);
        verify(async).queryVectors(captor.capture());
        var query = captor.getValue();
        assertThat(query.topK()).isEqualTo(100);
        assertThat(query.filter().asMap()).containsKey("genre");
        assertThat(query.queryVector().float32()).containsExactly(1f, 0f);

        var response = QueryVectorsResponse.builder()
                .vectors(
                        QueryOutputVector.builder()
                                .key("hit")
                                .distance(0.5f)
                                .metadata(Document.fromMap(Map.of(
                                        "content",
                                        Document.fromString("hello"),
                                        "genre",
                                        Document.fromString("scifi"))))
                                .build(),
                        QueryOutputVector.builder().key("low").distance(1f).build())
                .build();
        pending.complete(response);
        var matches = result.get(2, SECONDS).matches();
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).embeddingId()).isEqualTo("hit");
        assertThat(matches.get(0).score()).isEqualTo(0.75);
        assertThat(matches.get(0).embedded().text()).isEqualTo("hello");
        assertThat(matches.get(0).embedded().metadata().getString("genre")).isEqualTo("scifi");

        when(sync.queryVectors(query)).thenReturn(response);
        assertThat(store.search(request).matches()).isEqualTo(matches);
    }

    @Test
    @Timeout(10)
    void cancellation_should_reach_the_pending_sdk_query() {
        var pending = new CompletableFuture<QueryVectorsResponse>();
        when(async.queryVectors(any(QueryVectorsRequest.class))).thenReturn(pending);

        var result = store().searchAsync(REQUEST);
        assertThat(result.cancel(true)).isTrue();
        assertThat(pending).isCancelled();
        verifyNoInteractions(sync);
    }

    @Test
    void should_treat_a_wrapped_missing_index_as_empty() throws Exception {
        var missing = NotFoundException.builder().message("missing index").build();
        when(async.queryVectors(any(QueryVectorsRequest.class)))
                .thenReturn(CompletableFuture.failedFuture(new CompletionException(missing)));

        assertThat(store().searchAsync(REQUEST).get(2, SECONDS).matches()).isEmpty();
    }

    @Test
    void should_return_failed_futures_for_sdk_errors_and_invalid_inputs() {
        var failure = new IllegalStateException("failed before dispatch");
        var other = new IllegalArgumentException("failed after dispatch");
        when(async.queryVectors(any(QueryVectorsRequest.class)))
                .thenThrow(failure)
                .thenReturn(CompletableFuture.failedFuture(other));
        var store = store();

        assertThat(store.searchAsync(null)).isCompletedExceptionally();
        verifyNoInteractions(async, sync);
        assertThat(store.searchAsync(REQUEST))
                .failsWithin(Duration.ofSeconds(2))
                .withThrowableThat()
                .havingCause()
                .isSameAs(failure);
        assertThat(store.searchAsync(REQUEST))
                .failsWithin(Duration.ofSeconds(2))
                .withThrowableThat()
                .havingCause()
                .isSameAs(other);
    }

    @Test
    void a_custom_sync_client_should_never_fall_back_to_default_aws_settings() {
        var store = builder().s3VectorsClient(sync).build();

        assertThat(store.searchAsync(REQUEST))
                .failsWithin(Duration.ofSeconds(2))
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(AsyncNotSupportedException.class);
        verifyNoInteractions(sync);
    }

    @Test
    void closing_the_store_should_leave_a_supplied_async_client_open() {
        var store = store();
        store.close();

        verify(async, never()).close();
        verify(sync).close();
        assertThat(store.searchAsync(REQUEST))
                .failsWithin(Duration.ofSeconds(2))
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void should_create_a_default_async_client_only_once_and_close_it_with_the_store() throws Exception {
        var clientBuilder = mock(S3VectorsAsyncClientBuilder.class, RETURNS_SELF);
        when(clientBuilder.build()).thenReturn(async);
        when(async.queryVectors(any(QueryVectorsRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        QueryVectorsResponse.builder().build()));
        var credentials = AnonymousCredentialsProvider.create();
        try (var factory = mockStatic(S3VectorsAsyncClient.class)) {
            factory.when(S3VectorsAsyncClient::builder).thenReturn(clientBuilder);
            try (var store = builder()
                    .region("us-west-2")
                    .credentialsProvider(credentials)
                    .timeout(Duration.ofSeconds(7))
                    .build()) {
                factory.verifyNoInteractions();

                store.searchAsync(REQUEST).get(2, SECONDS);
                store.searchAsync(REQUEST).get(2, SECONDS);

                verify(clientBuilder).region(Region.US_WEST_2);
                verify(clientBuilder).credentialsProvider(credentials);
                var overrides = ArgumentCaptor.forClass(ClientOverrideConfiguration.class);
                verify(clientBuilder).overrideConfiguration(overrides.capture());
                assertThat(overrides.getValue().apiCallTimeout()).contains(Duration.ofSeconds(7));
                verify(clientBuilder).build();
            }
        }
        verify(async).close();
    }
}
