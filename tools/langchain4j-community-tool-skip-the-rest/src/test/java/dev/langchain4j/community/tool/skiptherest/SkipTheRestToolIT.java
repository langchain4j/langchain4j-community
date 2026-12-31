package dev.langchain4j.community.tool.skiptherest;

import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Calls the live Skip The Rest API, which needs no key. Runs only when {@code SKIP_THE_REST_LIVE} is set, so that the
 * build depends neither on the API being up nor on its data. The last test also needs {@code OPENAI_API_KEY}.
 */
@EnabledIfEnvironmentVariable(named = "SKIP_THE_REST_LIVE", matches = ".+")
class SkipTheRestToolIT {

    interface Assistant {
        Result<String> chat(String userMessage);
    }

    private final SkipTheRestTool tool = SkipTheRestTool.builder().build();

    @Test
    void shouldListTheKinds() {
        assertThat(tool.listSoftwareKinds()).contains("- Booking appointments (");
    }

    @Test
    void shouldFindSoftwareForANeed() {
        assertThat(tool.findSoftware("booking appointments", 6))
                .contains(System.lineSeparator() + "1. ")
                .contains("Source: https://")
                .contains("(seen 20");
    }

    @Test
    void shouldGetThePriceOfOneTool() {
        assertThat(tool.getSoftwareCost("Calendly", 5))
                .startsWith("Calendly: ")
                .contains("Source: https://calendly.com/")
                .contains("This is for 5 people.");
    }

    @Test
    void shouldCompareTwoTools() {
        assertThat(tool.compareSoftware(List.of("Calendly", "Acuity Scheduling"), 5))
                .startsWith("Compared for 5 people:")
                .contains("- Calendly: ")
                .contains("- Acuity Scheduling: ");
    }

    @Test
    void shouldReturnTheReasonForAnUnknownTool() {
        assertThat(tool.getSoftwareCost("no such tool at all", 5))
                .startsWith("Error: Skip The Rest API request failed: HTTP 404. ");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
    void shouldAnswerThroughAnAiService() {
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(System.getenv("OPENAI_BASE_URL"))
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .organizationId(System.getenv("OPENAI_ORGANIZATION_ID"))
                .modelName(GPT_4_O_MINI)
                .temperature(0.0)
                .build();
        Assistant assistant =
                AiServices.builder(Assistant.class).chatModel(model).tools(tool).build();

        Result<String> result = assistant.chat("What does Calendly cost for 5 people?");

        assertThat(result.toolExecutions())
                .extracting(execution -> execution.request().name())
                .contains("getSoftwareCost");
        assertThat(result.content()).isNotBlank();
    }
}
