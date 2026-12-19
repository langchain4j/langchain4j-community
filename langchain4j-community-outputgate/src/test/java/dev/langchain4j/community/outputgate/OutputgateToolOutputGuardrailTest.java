package dev.langchain4j.community.outputgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSource;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.guardrail.GuardrailRequestParams;
import dev.langchain4j.guardrail.GuardrailResult;
import dev.langchain4j.guardrail.ToolOutputGuardrailRequest;
import dev.langchain4j.guardrail.ToolOutputGuardrailResult;
import io.github.ravismash.outputgate.SourceDocument;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OutputgateToolOutputGuardrailTest {

    private static final String SOURCE = "Of 120 people asked, 70 said yes and 50 said no.";

    @Test
    void should_pass_a_result_that_meets_the_contract() {
        OutputgateToolOutputGuardrail guardrail = new OutputgateToolOutputGuardrail(Contracts.survey());

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", Contracts.VALID));

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.successfulText()).isNull();
        assertThat(result.hasRewrittenContents()).isFalse();
    }

    @Test
    void should_withhold_a_result_that_fails_the_contract_and_list_the_violations() {
        OutputgateToolOutputGuardrail guardrail = new OutputgateToolOutputGuardrail(Contracts.survey());

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", Contracts.WRONG_TOTAL));

        assertThat(result.result()).isEqualTo(GuardrailResult.Result.FAILURE);
        assertThat(result.isFatal()).isFalse();
        assertThat(result.failureMessage())
                .startsWith("The result of the tool getSurvey was withheld because it did not pass these checks:\n")
                .contains("- total_responses: sum of options[*].count is 120 but total_responses is 130")
                .contains("(math)")
                .endsWith("or tell the user the data could not be verified.");
    }

    @Test
    void should_report_schema_violations_without_a_path() {
        OutputgateToolOutputGuardrail guardrail = new OutputgateToolOutputGuardrail(Contracts.survey());

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", "{\"question\": \"Q\"}"));

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.failureMessage()).contains("(schema)");
    }

    @Test
    void should_abort_when_fatal_on_violation() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.survey())
                .fatalOnViolation(true)
                .build();

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", Contracts.WRONG_TOTAL));

        assertThat(result.result()).isEqualTo(GuardrailResult.Result.FATAL);
        assertThat(result.failureMessage()).contains("total_responses");
    }

    @Test
    void should_use_the_tool_contract_before_the_contract_for_every_tool() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.grounded())
                .contract("getSurvey", Contracts.survey())
                .build();

        assertThat(guardrail.validate(request("getSurvey", Contracts.VALID)).isSuccess())
                .isTrue();
        assertThat(guardrail.validate(request("getFinding", Contracts.VALID)).isSuccess())
                .isFalse();
    }

    @Test
    void should_pass_results_of_tools_without_a_contract_unchecked() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract("getSurvey", Contracts.survey())
                .build();

        assertThat(guardrail.validate(request("getWeather", "sunny")).isSuccess())
                .isTrue();
        assertThat(guardrail.validate(request("getSurvey", "sunny")).isSuccess())
                .isFalse();
    }

    @Test
    void should_pass_error_results_unchecked() {
        OutputgateToolOutputGuardrail guardrail = new OutputgateToolOutputGuardrail(Contracts.survey());

        ToolOutputGuardrailResult result =
                guardrail.validate(request("getSurvey", List.of(new TextContent("Service unavailable")), true));

        assertThat(result.isSuccess()).isTrue();
    }

    @Test
    void should_fail_when_the_result_has_no_text() {
        OutputgateToolOutputGuardrail guardrail = new OutputgateToolOutputGuardrail(Contracts.survey());

        ToolOutputGuardrailResult result = guardrail.validate(
                request("getSurvey", List.of(ImageContent.from("https://example.com/chart.png")), false));

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.isFatal()).isFalse();
        assertThat(result.failureMessage())
                .isEqualTo("The tool getSurvey returned no text to check against its contract.");
    }

    @Test
    void should_abort_on_a_result_without_text_when_fatal_on_violation() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.survey())
                .fatalOnViolation(true)
                .build();

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", "  "));

        assertThat(result.isFatal()).isTrue();
    }

    @Test
    void should_check_quotes_against_the_source_document() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.grounded())
                .source(request -> SourceDocument.of(SOURCE))
                .build();

        assertThat(guardrail
                        .validate(request("getFinding", Contracts.quoting("70 said yes")))
                        .isSuccess())
                .isTrue();
        assertThat(guardrail
                        .validate(request("getFinding", Contracts.quoting("80 said yes")))
                        .failureMessage())
                .contains("finding: source_span.text \"80 said yes\" not found in the source document");
    }

    @Test
    void should_give_the_source_function_the_request() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.grounded())
                .source(request -> SourceDocument.of(request.toolArguments()))
                .build();

        ToolOutputGuardrailRequest request =
                request("getFinding", "{\"quote\": \"70 said yes\"}", Contracts.quoting("70 said yes"));

        assertThat(guardrail.validate(request).isSuccess()).isTrue();
    }

    @Test
    void should_use_a_custom_failure_message() {
        OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
                .contract(Contracts.survey())
                .failureMessage((toolName, verdict) ->
                        toolName + " failed " + verdict.violations().size() + " check(s)")
                .build();

        ToolOutputGuardrailResult result = guardrail.validate(request("getSurvey", Contracts.WRONG_TOTAL));

        assertThat(result.failureMessage()).isEqualTo("getSurvey failed 1 check(s)");
    }

    @Test
    void should_require_a_contract() {
        assertThatThrownBy(() -> OutputgateToolOutputGuardrail.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contract");
        assertThatThrownBy(() -> new OutputgateToolOutputGuardrail(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutputgateToolOutputGuardrail.builder().contract(" ", Contracts.survey()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutputgateToolOutputGuardrail.builder()
                        .contract(Contracts.survey())
                        .source(null)
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ToolOutputGuardrailRequest request(String toolName, String text) {
        return request(toolName, "{}", text);
    }

    private static ToolOutputGuardrailRequest request(String toolName, String arguments, String text) {
        return request(toolName, arguments, List.of(new TextContent(text)), false);
    }

    private static ToolOutputGuardrailRequest request(String toolName, List<Content> contents, boolean isError) {
        return request(toolName, "{}", contents, isError);
    }

    private static ToolOutputGuardrailRequest request(
            String toolName, String arguments, List<Content> contents, boolean isError) {
        return ToolOutputGuardrailRequest.builder()
                .toolExecutionRequest(ToolExecutionRequest.builder()
                        .id("call-1")
                        .name(toolName)
                        .arguments(arguments)
                        .build())
                .toolSpecification(ToolSpecification.builder().name(toolName).build())
                .toolSource(ToolSource.programmatic())
                .requestParams(GuardrailRequestParams.builder()
                        .userMessageTemplate("")
                        .variables(Map.of())
                        .build())
                .resultContents(contents)
                .isError(isError)
                .build();
    }
}
