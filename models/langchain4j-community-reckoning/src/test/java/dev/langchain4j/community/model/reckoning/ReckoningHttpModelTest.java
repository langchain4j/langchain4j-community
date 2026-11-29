package dev.langchain4j.community.model.reckoning;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReckoningHttpModelTest {

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    void chatModelUsesCurrentChatModelApi() {
        server.stubFor(post(urlEqualTo("/chat/completions"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"1","choices":[{"message":{"role":"assistant","content":"hello"},"finish_reason":"stop"}],"created":1,"model":"test"}
                                """)));

        ReckoningChatModel model = ReckoningChatModel.builder()
                .baseUrl(server.baseUrl())
                .modelName("test")
                .build();

        assertThat(model.chat("say hello")).isEqualTo("hello");
        server.verify(postRequestedFor(urlEqualTo("/chat/completions")).withRequestBody(equalToJson("""
                        {"messages":[{"content":"say hello","role":"user"}],"model":"test"}
                        """, true, true)));
    }

    @Test
    void embeddingModelMapsVectors() {
        server.stubFor(post(urlEqualTo("/embeddings"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"data":[{"index":0,"embedding":[0.25,0.5]}],"model":"test","object":"list"}
                                """)));

        ReckoningEmbeddingModel model = ReckoningEmbeddingModel.builder()
                .baseUrl(server.baseUrl())
                .modelName("test")
                .build();

        assertThat(model.embed("hello").content().vector()).containsExactly(0.25f, 0.5f);
    }
}
