package dev.langchain4j.community.store.embedding.s3;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3vectors.S3VectorsAsyncClient;
import software.amazon.awssdk.services.s3vectors.S3VectorsClient;

class S3VectorsEmbeddingStoreAsyncIT {

    @Test
    void should_query_with_the_aws_sdk_before_and_after_index_creation() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var indexExists = new AtomicBoolean();
        server.createContext("/QueryVectors", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                boolean found = indexExists.get();
                if (!found) {
                    exchange.getResponseHeaders().set("x-amzn-errortype", "NotFoundException");
                }
                String body = found ? """
                          {"distanceMetric":"cosine","vectors":[
                            {"key":"item-1","distance":0.5,"metadata":{"_page_content":"hello"}}
                          ]}
                          """ : "{\"message\":\"Index not found\"}";
                byte[] bytes = body.getBytes(UTF_8);
                exchange.sendResponseHeaders(found ? 200 : 404, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
        try (var sync = S3VectorsClient.builder()
                        .region(Region.US_EAST_1)
                        .credentialsProvider(credentials)
                        .endpointOverride(endpoint)
                        .build();
                var async = S3VectorsAsyncClient.builder()
                        .region(Region.US_EAST_1)
                        .credentialsProvider(credentials)
                        .endpointOverride(endpoint)
                        .build()) {
            var store = S3VectorsEmbeddingStore.builder()
                    .s3VectorsClient(sync)
                    .s3VectorsAsyncClient(async)
                    .vectorBucketName("test-bucket")
                    .indexName("test-index")
                    .build();
            var request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(Embedding.from(new float[] {1, 0}))
                    .maxResults(1)
                    .build();

            assertThat(store.searchAsync(request).get(5, SECONDS).matches()).isEmpty();

            indexExists.set(true);
            var matches = store.searchAsync(request).get(5, SECONDS).matches();
            assertThat(matches).isEqualTo(store.search(request).matches()).hasSize(1);
            assertThat(matches.get(0).embedded().text()).isEqualTo("hello");
        } finally {
            server.stop(0);
        }
    }
}
