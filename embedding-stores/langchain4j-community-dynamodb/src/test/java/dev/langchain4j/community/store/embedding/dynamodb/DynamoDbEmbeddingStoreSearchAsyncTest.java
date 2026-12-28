package dev.langchain4j.community.store.embedding.dynamodb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.AsyncNotSupportedException;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

@Timeout(30)
class DynamoDbEmbeddingStoreSearchAsyncTest {

    private static final long NOW = 1_000_000_000L;
    private static final String ENDPOINT_PROPERTY = "aws.endpointUrlDynamoDb";
    private static final AwsCredentialsProvider CREDENTIALS =
            StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));

    private static final String SEARCH_RESULTS = """
            {"SearchResults": [
              {"Score": 0.0, "Item": {"id": {"S": "live"}, "_page_content": {"S": "olá"}, "tenant": {"N": "42"}}},
              {"Score": 0.1, "Item": {"id": {"S": "expired"}, "_page_content": {"S": "old"}, "expiresAt": {"N": "1"}}},
              {"Score": 1.9, "Item": {"id": {"S": "distant"}, "_page_content": {"S": "far"}}}
            ]}
            """;

    private static final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private static volatile CountDownLatch responseAllowed;
    private static volatile int status;
    private static volatile String responseBody;

    private static HttpServer server;
    private static ExecutorService serverExecutor;
    private static DynamoDbClient syncClient;
    private static DynamoDbAsyncClient asyncClient;

    @BeforeAll
    static void startServer() throws IOException {
        serverExecutor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(serverExecutor);
        server.createContext("/", exchange -> {
            requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            await(responseAllowed);
            byte[] body = responseBody.getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/x-amz-json-1.0");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        URI endpoint = endpoint(server.getAddress().getPort());
        syncClient = DynamoDbClient.builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(CREDENTIALS)
                .build();
        asyncClient = asyncClient(endpoint);
    }

    @AfterAll
    static void stopServer() {
        asyncClient.close();
        syncClient.close();
        server.stop(0);
        serverExecutor.shutdownNow();
    }

    @BeforeEach
    void resetServer() {
        requestBodies.clear();
        responseAllowed = new CountDownLatch(1);
        status = 200;
        responseBody = SEARCH_RESULTS;
    }

    @AfterEach
    void releaseServer() {
        responseAllowed.countDown();
    }

    @Test
    void should_send_the_same_request_and_return_the_same_result_as_search() throws Exception {
        responseAllowed.countDown();
        DynamoDbEmbeddingStore store = store();
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding())
                .maxResults(7)
                .minScore(0.5)
                .filter(metadataKey("tenant").isEqualTo(42))
                .build();

        EmbeddingSearchResult<TextSegment> syncResult = store.search(request);
        EmbeddingSearchResult<TextSegment> asyncResult =
                store.searchAsync(request).get(10, SECONDS);

        assertThat(asyncResult.matches()).isEqualTo(syncResult.matches());
        assertThat(asyncResult.matches())
                .extracting(EmbeddingMatch::embeddingId)
                .containsExactly("live");
        assertThat(asyncResult.matches().get(0).embedded().text()).isEqualTo("olá");
        assertThat(requestBodies).hasSize(2);
        assertThat(requestBodies.get(1)).isEqualTo(requestBodies.get(0)).contains("tenant");
    }

    @Test
    void should_not_block_the_calling_thread() throws Exception {
        CompletableFuture<EmbeddingSearchResult<TextSegment>> future = store().searchAsync(request());

        assertThat(future).isNotDone();

        responseAllowed.countDown();
        assertThat(future.get(10, SECONDS).matches()).isNotEmpty();
    }

    @Test
    void should_return_no_matches_when_the_table_does_not_exist() throws Exception {
        responseAllowed.countDown();
        failWith("ResourceNotFoundException");

        assertThat(store().searchAsync(request()).get(10, SECONDS).matches()).isEmpty();
    }

    @Test
    void should_fail_the_future_with_the_exception_of_the_sdk() {
        responseAllowed.countDown();
        failWith("ValidationException");
        CompletableFuture<EmbeddingSearchResult<TextSegment>> future = store().searchAsync(request());

        assertThatThrownBy(() -> future.get(10, SECONDS)).cause().isInstanceOf(DynamoDbException.class);
    }

    @Test
    void should_fail_the_future_when_the_filter_is_not_supported() {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding())
                .filter(metadataKey("tenant").isGreaterThan(42))
                .build();

        CompletableFuture<EmbeddingSearchResult<TextSegment>> future = store().searchAsync(request);

        assertThatThrownBy(() -> future.get(10, SECONDS)).cause().isInstanceOf(UnsupportedOperationException.class);
        assertThat(requestBodies).isEmpty();
    }

    @Test
    void should_abort_the_request_when_the_future_is_cancelled() throws Exception {
        try (ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                DynamoDbAsyncClient client = asyncClient(endpoint(serverSocket.getLocalPort()))) {
            CompletableFuture<EmbeddingSearchResult<TextSegment>> future = DynamoDbEmbeddingStore.builder()
                    .dynamoDbClient(syncClient)
                    .dynamoDbAsyncClient(client)
                    .tableName("t")
                    .indexName("i")
                    .build()
                    .searchAsync(request());

            try (Socket connection = serverSocket.accept()) {
                connection.setSoTimeout(10_000);
                InputStream input = connection.getInputStream();
                assertThat(input.read()).isEqualTo('P');

                future.cancel(true);

                assertThatCode(() -> readUntilClosed(input)).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void should_report_async_as_not_supported_when_only_a_custom_sync_client_is_set() {
        DynamoDbEmbeddingStore store = DynamoDbEmbeddingStore.builder()
                .dynamoDbClient(syncClient)
                .tableName("t")
                .indexName("i")
                .build();

        CompletableFuture<EmbeddingSearchResult<TextSegment>> future = store.searchAsync(request());

        assertThatThrownBy(() -> future.get(10, SECONDS))
                .cause()
                .isInstanceOf(AsyncNotSupportedException.class)
                .hasMessageContaining("dynamoDbAsyncClient");
    }

    @Test
    void should_create_its_own_async_client_and_reject_searches_once_closed() throws Exception {
        responseAllowed.countDown();
        System.setProperty(
                ENDPOINT_PROPERTY, endpoint(server.getAddress().getPort()).toString());
        try {
            DynamoDbEmbeddingStore store = DynamoDbEmbeddingStore.builder()
                    .region("us-east-1")
                    .credentialsProvider(CREDENTIALS)
                    .tableName("t")
                    .indexName("i")
                    .build();

            assertThat(store.searchAsync(request()).get(10, SECONDS).matches()).isNotEmpty();

            store.close();
            CompletableFuture<EmbeddingSearchResult<TextSegment>> future = store.searchAsync(request());

            assertThatThrownBy(() -> future.get(10, SECONDS)).cause().isInstanceOf(IllegalStateException.class);
            assertThat(requestBodies).hasSize(1);
        } finally {
            System.clearProperty(ENDPOINT_PROPERTY);
        }
    }

    @Test
    void should_not_close_a_supplied_async_client() throws Exception {
        responseAllowed.countDown();
        store().close();

        assertThat(store().searchAsync(request()).get(10, SECONDS).matches()).isNotEmpty();
    }

    private DynamoDbEmbeddingStore store() {
        return DynamoDbEmbeddingStore.builder()
                .dynamoDbClient(syncClient)
                .dynamoDbAsyncClient(asyncClient)
                .tableName("t")
                .indexName("i")
                .ttlAttribute("expiresAt")
                .clock(Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC))
                .build();
    }

    private static void failWith(String errorType) {
        status = 400;
        responseBody = "{\"__type\": \"com.amazonaws.dynamodb.v20120810#" + errorType + "\", \"message\": \"failed\"}";
    }

    private static DynamoDbAsyncClient asyncClient(URI endpoint) {
        return DynamoDbAsyncClient.builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(CREDENTIALS)
                .build();
    }

    private static URI endpoint(int port) {
        return URI.create("http://127.0.0.1:" + port);
    }

    private static EmbeddingSearchRequest request() {
        return EmbeddingSearchRequest.builder().queryEmbedding(embedding()).build();
    }

    private static Embedding embedding() {
        return Embedding.from(new float[] {0.1f, 0.2f, 0.3f});
    }

    private static void readUntilClosed(InputStream input) throws IOException {
        try {
            input.transferTo(OutputStream.nullOutputStream());
        } catch (SocketException e) {
            assertThat(e).hasMessageContaining("reset");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
