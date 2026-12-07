package dev.langchain4j.community.model.reckoning.embedded;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.ToolChoice;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonRawSchema;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "reckoning.it", matches = "true")
class ReckoningEmbeddedQwen4BToolsIT {

    private static ReckoningEmbeddedChatModel model;

    @BeforeAll
    static void loadCachedModel() {
        model = ReckoningEmbeddedChatModel.fromPretrained(
                "Qwen",
                "Qwen3-4B-JQ4",
                dev.langchain4j.model.chat.request.ChatRequestParameters.builder()
                        .build(),
                Map.of("enable_thinking", false));
    }

    @AfterAll
    static void closeModel() {
        if (model != null) {
            model.close();
        }
    }

    @Test
    @Disabled("ToolChoice.REQUIRED is not supported by embedded Reckoning")
    void qwenCallsWeatherTool() {
        ToolSpecification weather = ToolSpecification.builder()
                .name("get_weather")
                .description("Get the current weather for a city")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("city")
                        .required("city")
                        .build())
                .build();

        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(UserMessage.from(
                        "You must call get_weather now. Find the weather in Paris and do not answer with prose."))
                .parameters(ChatRequestParameters.builder()
                        .temperature(0.0)
                        .maxOutputTokens(64)
                        .toolSpecifications(List.of(weather))
                        .toolChoice(ToolChoice.REQUIRED)
                        .build())
                .build());

        assertThat(response.aiMessage().toolExecutionRequests())
                .withFailMessage("Qwen tool diagnostics: %s", response.aiMessage())
                .hasSize(1);
        assertThat(response.aiMessage().toolExecutionRequests().get(0).id()).isNotBlank();
        assertThat(response.aiMessage().toolExecutionRequests().get(0).name()).isEqualTo("get_weather");
        assertThat(response.aiMessage().toolExecutionRequests().get(0).arguments())
                .containsIgnoringCase("Paris");
    }

    @Test
    void qwenRespectsJsonResponseFormatWithSchema() {
        ResponseFormat format = ResponseFormat.builder()
                .type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder()
                        .name("Answer")
                        .rootElement(JsonObjectSchema.builder()
                                .addStringProperty("city")
                                .required("city")
                                .build())
                        .build())
                .build();
        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(UserMessage.from("What is the capital of Germany?"))
                .parameters(ChatRequestParameters.builder()
                        .temperature(0.0)
                        .maxOutputTokens(128)
                        .responseFormat(format)
                        .build())
                .build());

        assertThat(response.aiMessage().text()).contains("Berlin");
    }

    @Test
    void qwenRespectsJsonRawSchemaResponseFormat() {
        ResponseFormat format = ResponseFormat.builder()
                .type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder()
                        .name("Answer")
                        .rootElement(JsonRawSchema.from("""
                                {"type":"object","properties":{"city":{"type":"string"}},"required":["city"],"additionalProperties":false}
                                """))
                        .build())
                .build();
        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(UserMessage.from("What is the capital of Germany?"))
                .parameters(ChatRequestParameters.builder()
                        .temperature(0.0)
                        .maxOutputTokens(128)
                        .responseFormat(format)
                        .build())
                .build());

        assertThat(response.aiMessage().text()).contains("Berlin");
    }

    @Test
    @Disabled("Reckoning does not yet orchestrate tool calls and schema-constrained final JSON in one generation")
    void qwenExecutesToolWithJsonResponseFormatAndSchema() {
        ToolSpecification weather = ToolSpecification.builder()
                .name("get_weather")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("city")
                        .required("city")
                        .build())
                .build();
        ResponseFormat format = ResponseFormat.builder()
                .type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder()
                        .name("weather")
                        .rootElement(JsonObjectSchema.builder()
                                .addEnumProperty("weather", List.of("sunny", "rainy"))
                                .build())
                        .build())
                .build();
        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(UserMessage.from("What is the weather in Munich?"))
                .parameters(ChatRequestParameters.builder()
                        .temperature(0.0)
                        .maxOutputTokens(128)
                        .toolSpecifications(List.of(weather))
                        .responseFormat(format)
                        .build())
                .build());

        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        assertThat(response.aiMessage().toolExecutionRequests().get(0).name()).isEqualTo("get_weather");
    }
}
