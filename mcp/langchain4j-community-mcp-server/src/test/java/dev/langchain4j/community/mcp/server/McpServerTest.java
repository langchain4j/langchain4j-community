package dev.langchain4j.community.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.mcp.protocol.McpCallToolResult;
import dev.langchain4j.mcp.protocol.McpErrorResponse;
import dev.langchain4j.mcp.protocol.McpInitializeResult;
import dev.langchain4j.mcp.protocol.McpJsonRpcMessage;
import dev.langchain4j.mcp.protocol.McpListToolsResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpServerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void should_return_null_for_missing_method() {
        McpServer server = new McpServer(List.of(new Calculator()));

        McpJsonRpcMessage response = server.handle(OBJECT_MAPPER.createObjectNode());
        assertThat(response).isNull();
    }

    @Test
    void should_return_invalid_request_error_for_missing_method_with_id() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpErrorResponse.class);

        McpErrorResponse errorResponse = (McpErrorResponse) response;
        assertThat(errorResponse.getError().getCode()).isEqualTo(-32600);
        assertThat(errorResponse.getError().getMessage()).contains("Invalid Request");
    }

    @Test
    void should_return_null_for_missing_id() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("method", "tools/list");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isNull();
    }

    @Test
    void should_return_null_for_non_numeric_id() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", "string-id");
        request.put("method", "tools/list");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isNull();
    }

    @Test
    void should_return_error_for_unknown_method() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "does/not/exist");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpErrorResponse.class);

        McpErrorResponse errorResponse = (McpErrorResponse) response;
        assertThat(errorResponse.getError().getCode()).isEqualTo(-32601);
        assertThat(errorResponse.getError().getMessage()).contains("Method not found");
    }

    @Test
    void should_return_initialize_response_with_default_protocol_version() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpInitializeResult.class);

        McpInitializeResult initializeResult = (McpInitializeResult) response;
        assertThat(initializeResult.getResult().getProtocolVersion()).isEqualTo("2025-06-18");
        assertThat(initializeResult.getResult().getCapabilities().getTools()).isNotNull();
        assertThat(initializeResult.getResult().getServerInfo().getName()).isEqualTo("LangChain4j");
        assertThat(initializeResult.getResult().getServerInfo().getVersion()).isNotBlank();
    }

    @Test
    void should_return_initialize_response_with_requested_protocol_version() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("protocolVersion", "2025-06-18");

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpInitializeResult.class);

        McpInitializeResult initializeResult = (McpInitializeResult) response;
        assertThat(initializeResult.getResult().getProtocolVersion()).isEqualTo("2025-06-18");
    }

    @Test
    void should_offer_latest_protocol_version_when_requested_one_is_not_supported() {
        McpServer server = new McpServer(List.of(new Calculator()));

        McpJsonRpcMessage response = server.handle(initialize("2099-01-01"));

        assertThat(((McpInitializeResult) response).getResult().getProtocolVersion())
                .isEqualTo("2025-06-18");
    }

    @Test
    void should_accept_older_supported_protocol_version() {
        McpServer server = new McpServer(List.of(new Calculator()));

        McpJsonRpcMessage response = server.handle(initialize("2024-11-05"));

        assertThat(((McpInitializeResult) response).getResult().getProtocolVersion())
                .isEqualTo("2024-11-05");
    }

    @Test
    void should_answer_ping_with_empty_result() throws Exception {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 5);
        request.put("method", "ping");

        JsonNode json = OBJECT_MAPPER.valueToTree(server.handle(request));

        assertThat(json.get("id").asLong()).isEqualTo(5);
        assertThat(json.get("result").isObject()).isTrue();
        assertThat(json.get("result").isEmpty()).isTrue();
        assertThat(json.has("error")).isFalse();
    }

    @Test
    void should_return_invalid_params_without_internal_details_when_params_have_wrong_types() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.putObject("protocolVersion");
        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");
        request.set("params", params);

        McpErrorResponse response = (McpErrorResponse) server.handle(request);

        assertThat(response.getError().getCode()).isEqualTo(-32602);
        assertThat(response.getError().getMessage()).isEqualTo("Invalid params");
    }

    private static ObjectNode initialize(String protocolVersion) {
        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");
        request.putObject("params").put("protocolVersion", protocolVersion);
        return request;
    }

    @Test
    void should_list_tools() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/list");
        request.set("params", OBJECT_MAPPER.createObjectNode());

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpListToolsResult.class);

        McpListToolsResult listToolsResult = (McpListToolsResult) response;
        assertThat(listToolsResult.getResult().getTools())
                .extracting(tool -> String.valueOf(tool.get("name")))
                .contains("add");
    }

    @Test
    void should_execute_tool_call() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode arguments = OBJECT_MAPPER.createObjectNode();
        arguments.put("a", 1);
        arguments.put("b", 2);
        arguments.put("arg0", 1);
        arguments.put("arg1", 2);

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "add");
        params.set("arguments", arguments);

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isNull();
        assertThat(callToolResult.getResult().getContent()).hasSize(1);
        assertThat(toolResultText(callToolResult)).isEqualTo("3");
    }

    @Test
    void should_return_error_when_tool_name_is_missing() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.set("arguments", OBJECT_MAPPER.createObjectNode());

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpErrorResponse.class);

        McpErrorResponse errorResponse = (McpErrorResponse) response;
        assertThat(errorResponse.getError().getCode()).isEqualTo(-32602);
        assertThat(errorResponse.getError().getMessage()).contains("Missing tool name");
    }

    @Test
    void should_return_error_when_tool_does_not_exist() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "doesNotExist");
        params.set("arguments", OBJECT_MAPPER.createObjectNode());

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isTrue();
        assertThat(callToolResult.getResult().getContent()).hasSize(1);
        assertThat(toolResultText(callToolResult)).contains("Unknown tool");
    }

    @Test
    void should_return_error_when_tool_execution_fails() {
        McpServer server = new McpServer(List.of(new ErrorTool()));

        ObjectNode arguments = OBJECT_MAPPER.createObjectNode();
        arguments.put("input", "boom");
        arguments.put("arg0", "boom");

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "fail");
        params.set("arguments", arguments);

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isTrue();
        assertThat(toolResultText(callToolResult)).contains("Invalid input");
    }

    @Test
    void should_not_throw_when_arguments_are_not_an_object() {
        McpServer server = new McpServer(List.of(new RequiredInputTool()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "echo");
        params.put("arguments", "not-an-object");

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isTrue();
        assertThat(toolResultText(callToolResult)).contains("Missing input");
    }

    @Test
    void should_fail_fast_on_duplicated_tool_name() {
        assertThatThrownBy(() -> new McpServer(List.of(new DuplicateTool())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Tool names must be unique");
    }

    private static String toolResultText(McpCallToolResult result) {
        return (String) result.getResult().getContent().get(0).get("text");
    }

    static class Calculator {
        @Tool
        public long add(long a, long b) {
            return a + b;
        }
    }

    static class ErrorTool {
        @Tool
        public String fail(String input) {
            throw new IllegalArgumentException("Invalid input");
        }
    }

    static class RequiredInputTool {
        @Tool
        public String echo(String input) {
            if (input == null) {
                throw new IllegalArgumentException("Missing input");
            }
            return input;
        }
    }

    static class DuplicateTool {
        @Tool(name = "duplicate")
        public String first() {
            return "first";
        }

        @Tool(name = "duplicate")
        public String second() {
            return "second";
        }
    }

    @SuppressWarnings("unused")
    static class ToolWithMeta {
        @Tool(metadata = "{\"key\": \"value\"}")
        public String echo(String input) {
            return input;
        }
    }

    @Test
    void should_not_crash_on_invalid_params_shape() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "initialize");
        request.put("params", "not-an-object");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpInitializeResult.class);
    }

    @Test
    void should_not_crash_on_non_object_cursor_params() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/list");
        request.put("params", "not-an-object");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpListToolsResult.class);
    }

    @Test
    void should_not_crash_when_params_is_missing() {
        McpServer server = new McpServer(List.of(new Calculator()));

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpErrorResponse.class);
    }

    @Test
    void should_execute_tool_call_with_null_arguments_field() {
        McpServer server = new McpServer(List.of(new EchoTool()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "echo");
        params.putNull("arguments");

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isNull();
        assertThat(toolResultText(callToolResult)).isEqualTo("Success");
    }

    static class EchoTool {
        @Tool
        public void echo() {}
    }

    @Test
    void should_allow_custom_tool_execution_result_to_be_serialized() {
        McpServer server = new McpServer(List.of(new ComplexReturnTool()));

        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        params.put("name", "complex");
        params.set("arguments", OBJECT_MAPPER.createObjectNode());

        ObjectNode request = OBJECT_MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);

        McpJsonRpcMessage response = server.handle(request);
        assertThat(response).isInstanceOf(McpCallToolResult.class);

        McpCallToolResult callToolResult = (McpCallToolResult) response;
        assertThat(callToolResult.getResult().getIsError()).isNull();
        assertThat(toolResultText(callToolResult)).contains("value");
    }

    static class ComplexReturnTool {
        @Tool
        public Map<String, Object> complex() {
            return Map.of("key", "value");
        }
    }
}
