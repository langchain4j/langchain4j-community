package dev.langchain4j.community.model.reckoning;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.output.FinishReason;
import java.util.List;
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
    void chatModelDefaultsMissingFinishReasonToStop() {
        server.stubFor(post(urlEqualTo("/chat/completions"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"1","choices":[{"message":{"role":"assistant","content":"hello"}}],"created":1,"model":"test"}
                                """)));

        var response = ReckoningChatModel.builder()
                .baseUrl(server.baseUrl())
                .modelName("test")
                .build()
                .chat(ChatRequest.builder()
                        .messages(UserMessage.from("say hello"))
                        .build());

        assertThat(response.metadata().finishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void chatModelAcceptsToolCallsWithMissingIdAndArgumentsInHistory() {
        server.stubFor(post(urlEqualTo("/chat/completions"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"1","choices":[{"message":{"role":"assistant","content":"hello"},"finish_reason":"stop"}],"created":1,"model":"test"}
                                """)));

        var response = ReckoningChatModel.builder()
                .baseUrl(server.baseUrl())
                .modelName("test")
                .build()
                .chat(ChatRequest.builder()
                        .messages(List.of(
                                UserMessage.from("use the no-argument tool"),
                                AiMessage.from(ToolExecutionRequest.builder()
                                        .name("noargs")
                                        .build())))
                        .build());

        assertThat(response.aiMessage().text()).isEqualTo("hello");
        server.verify(postRequestedFor(urlEqualTo("/chat/completions")));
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

    @Test
    void chatModelMapsToolCalls() {
        server.stubFor(post(urlEqualTo("/chat/completions"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":"1","choices":[{"message":{"role":"assistant","tool_calls":[{"id":"call-1","type":"function","function":{"name":"weather","arguments":"{\\"city\\":\\"Paris\\"}"}}]},"finish_reason":"tool_calls"}],"created":1,"model":"test"}
                                """)));

        ToolSpecification weather = ToolSpecification.builder()
                .name("weather")
                .parameters(JsonObjectSchema.builder().addStringProperty("city").build())
                .build();
        var response = ReckoningChatModel.builder()
                .baseUrl(server.baseUrl())
                .modelName("test")
                .build()
                .chat(ChatRequest.builder()
                        .messages(UserMessage.from("Weather in Paris"))
                        .toolSpecifications(weather)
                        .build());

        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        assertThat(response.aiMessage().toolExecutionRequests().get(0).id()).isEqualTo("call-1");
        assertThat(response.aiMessage().toolExecutionRequests().get(0).name()).isEqualTo("weather");
        assertThat(response.aiMessage().toolExecutionRequests().get(0).arguments())
                .isEqualTo("{\"city\":\"Paris\"}");
    }
}
