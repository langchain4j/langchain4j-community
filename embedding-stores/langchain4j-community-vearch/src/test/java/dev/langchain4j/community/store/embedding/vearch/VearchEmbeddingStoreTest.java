package dev.langchain4j.community.store.embedding.vearch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.exception.UnsupportedFeatureException;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import org.junit.jupiter.api.Test;

class VearchEmbeddingStoreTest {

    @Test
    void should_fail_search_with_filter_without_sending_search_request() {
        WireMockServer wireMockServer = new WireMockServer(0);
        wireMockServer.start();
        try {
            // the constructor checks that the database and the space exist; stub both so nothing is created
            wireMockServer.stubFor(get(urlEqualTo("/dbs"))
                    .willReturn(aResponse()
                            .withHeader("Content-Type", "application/json")
                            .withBody("{\"code\":0,\"msg\":\"success\",\"data\":[{\"id\":1,\"name\":\"test_db\"}]}")));
            wireMockServer.stubFor(
                    get(urlEqualTo("/dbs/test_db/spaces"))
                            .willReturn(
                                    aResponse()
                                            .withHeader("Content-Type", "application/json")
                                            .withBody(
                                                    "{\"code\":0,\"msg\":\"success\",\"data\":[{\"id\":1,\"space_name\":\"test_space\"}]}")));

            VearchEmbeddingStore store = VearchEmbeddingStore.builder()
                    .baseUrl(wireMockServer.baseUrl())
                    .vearchConfig(VearchConfig.builder()
                            .databaseName("test_db")
                            .spaceName("test_space")
                            .dimension(2)
                            .build())
                    .build();

            EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(Embedding.from(new float[] {1f, 2f}))
                    .filter(metadataKey("userId").isEqualTo("1"))
                    .build();

            assertThatThrownBy(() -> store.search(request))
                    .isExactlyInstanceOf(UnsupportedFeatureException.class)
                    .hasMessage("VearchEmbeddingStore does not support EmbeddingSearchRequest.filter(). "
                            + "Use an embedding store that supports filtering by metadata.");

            wireMockServer.verify(0, postRequestedFor(urlEqualTo("/document/search")));
        } finally {
            wireMockServer.stop();
        }
    }
}
