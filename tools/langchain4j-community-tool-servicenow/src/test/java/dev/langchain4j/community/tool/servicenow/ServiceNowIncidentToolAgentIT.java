package dev.langchain4j.community.tool.servicenow;

import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * End-to-end agent test: an OpenAI model drives the tool against a real ServiceNow instance
 * (e.g. a Personal Developer Instance).
 * <p>
 * Required env vars: OPENAI_API_KEY, SERVICENOW_INSTANCE_URL, SERVICENOW_USERNAME, SERVICENOW_PASSWORD.
 * Optional: OPENAI_BASE_URL (e.g. the LangChain4j demo proxy together with the {@code demo} key).
 */
@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "SERVICENOW_INSTANCE_URL", matches = ".+")
class ServiceNowIncidentToolAgentIT {

    private static final Logger logger = LoggerFactory.getLogger(ServiceNowIncidentToolAgentIT.class);

    interface ItsmAssistant {
        @SystemMessage("You are an IT service desk analyst. Use the ServiceNow tools to look up data. "
                + "Never invent incident numbers.")
        Result<String> chat(String userMessage);
    }

    private static String openAiBaseUrl() {
        String value = System.getenv("OPENAI_BASE_URL");
        return (value == null || value.isBlank()) ? null : value;
    }

    @Test
    void should_summarize_critical_incidents_from_pdi() {
        ServiceNowIncidentTool tool = ServiceNowIncidentTool.builder()
                .baseUrl(System.getenv("SERVICENOW_INSTANCE_URL"))
                .authentication(ServiceNowClient.Authentication.basic(
                        System.getenv("SERVICENOW_USERNAME"), System.getenv("SERVICENOW_PASSWORD")))
                .build();

        ItsmAssistant assistant = AiServices.builder(ItsmAssistant.class)
                .chatModel(OpenAiChatModel.builder()
                        .baseUrl(openAiBaseUrl())
                        .apiKey(System.getenv("OPENAI_API_KEY"))
                        .modelName(GPT_4_O_MINI)
                        .temperature(0.0)
                        .logRequests(true)
                        .logResponses(true)
                        .build())
                .tools(tool)
                .build();

        Result<String> result = assistant.chat(
                "Summarize the most recently updated active priority 1 incidents, then show details of the first one.");

        logger.info("Tool calls: {}", result.toolExecutions());
        logger.info("Answer:\n{}", result.content());

        assertThat(result.toolExecutions())
                .anySatisfy(execution -> assertThat(execution.request().name()).isEqualTo("searchIncidents"));
        assertThat(result.content()).isNotBlank();
    }
}
