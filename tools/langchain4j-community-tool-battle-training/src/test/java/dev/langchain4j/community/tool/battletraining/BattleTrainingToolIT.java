package dev.langchain4j.community.tool.battletraining;

import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolExecution;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "BATTLE_TRAINING_LIVE", matches = ".+")
class BattleTrainingToolIT {

    interface Assistant {
        Result<String> chat(String userMessage);
    }

    @Test
    void shouldReadTheLadderFromTheRealApi() {
        BattleTrainingTool tool = BattleTrainingTool.builder().build();

        String result = tool.getLadder(3);

        assertThat(result).isNotBlank().doesNotStartWith("Error:");
    }

    @Test
    void shouldReadArenaStatusFromTheRealApi() {
        BattleTrainingTool tool = BattleTrainingTool.builder().build();

        String result = tool.getStatus();

        assertThat(result).isNotBlank().doesNotStartWith("Error:");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
    void shouldAnswerAnArenaQuestionThroughTheTool() {
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(System.getenv("OPENAI_BASE_URL"))
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .organizationId(System.getenv("OPENAI_ORGANIZATION_ID"))
                .modelName(GPT_4_O_MINI)
                .temperature(0.0)
                .strictTools(true)
                .build();
        BattleTrainingTool tool = BattleTrainingTool.builder().build();
        Assistant assistant =
                AiServices.builder(Assistant.class).chatModel(model).tools(tool).build();

        Result<String> result = assistant.chat(
                "Use the battle.training tool to list the top 3 bots on the ladder now, then summarize.");

        assertThat(result.toolExecutions()).isNotEmpty();
        ToolExecution execution = result.toolExecutions().get(0);
        assertThat(execution.request().name()).isEqualTo("getLadder");
        assertThat(execution.result()).isNotBlank();
        assertThat(result.content()).isNotBlank();
    }
}
