package dev.langchain4j.community.tool.servicenow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ServiceNowIncidentToolTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static ObjectNode incident(String number, String shortDescription, String state, String priority) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("number", number);
        node.put("short_description", shortDescription);
        node.put("state", state);
        node.put("priority", priority);
        node.put("assigned_to", "Beth Anglin");
        node.put("assignment_group", "Network");
        node.put("sys_updated_on", "2026-12-16 10:00:00");
        return node;
    }

    private static String resultOf(ObjectNode... records) {
        ObjectNode response = OBJECT_MAPPER.createObjectNode();
        ArrayNode result = response.putArray("result");
        for (ObjectNode record : records) {
            result.add(record);
        }
        return response.toString();
    }

    private static ServiceNowIncidentTool tool(TestServer server) {
        return ServiceNowIncidentTool.builder()
                .baseUrl(server.baseUrl() + "/")
                .authentication(ServiceNowClient.Authentication.basic("admin", "secret"))
                .timeout(Duration.ofSeconds(5))
                .maxResults(3)
                .build();
    }

    @Test
    void getIncident_formatsDetailsAndSendsExpectedRequest() throws Exception {
        ObjectNode record = incident("INC0010001", "Email server down", "In Progress", "1 - Critical");
        record.put("description", "d".repeat(600));
        record.put("cmdb_ci", "EXCH-SD-05");

        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(record), recorded)) {
            String response = tool(server).getIncident("INC0010001");

            assertThat(response)
                    .contains("[INC0010001] Email server down")
                    .contains("State: In Progress | Priority: 1 - Critical")
                    .contains("CI: EXCH-SD-05")
                    .contains("Assigned to: Beth Anglin | Group: Network")
                    .contains("Description: " + "d".repeat(500) + "...");

            RecordedRequest request = recorded.get();
            assertThat(request.method).isEqualTo("GET");
            assertThat(request.path).isEqualTo("/api/now/table/incident");
            assertThat(request.query)
                    .contains("sysparm_query=number=INC0010001")
                    .contains("sysparm_limit=1")
                    .contains("sysparm_display_value=true")
                    .contains("sysparm_exclude_reference_link=true");
            assertThat(request.authorization).startsWith("Basic ");
        }
    }

    @Test
    void getIncident_returnsNotFoundMessage() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(), recorded)) {
            assertThat(tool(server).getIncident("INC9999999")).isEqualTo("Incident INC9999999 not found.");
        }
    }

    @Test
    void searchIncidents_listsResultsAndAppendsOrdering() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        String body = resultOf(
                incident("INC0010001", "Email server down", "In Progress", "1 - Critical"),
                incident("INC0010002", "VPN unstable", "New", "1 - Critical"));
        try (TestServer server = startServer(200, body, recorded)) {
            String response = tool(server).searchIncidents("active=true^priority=1");

            assertThat(response.lines()).hasSize(2);
            assertThat(response)
                    .contains("- [INC0010001] Email server down (In Progress) | Priority: 1 - Critical")
                    .contains("- [INC0010002] VPN unstable (New)");
            assertThat(recorded.get().query)
                    .contains("sysparm_query=active=true^priority=1^ORDERBYDESCsys_updated_on")
                    .contains("sysparm_limit=3");
        }
    }

    @Test
    void searchIncidents_handlesEmptyResult() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(), recorded)) {
            assertThat(tool(server).searchIncidents("priority=1")).isEqualTo("No incidents found.");
        }
    }

    @Test
    void errorsAreReturnedAsToolText() throws Exception {
        String error = "{\"error\":{\"message\":\"User Not Authenticated\","
                + "\"detail\":\"Required to provide Auth information\"},\"status\":\"failure\"}";
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(401, error, recorded)) {
            assertThat(tool(server).searchIncidents("active=true"))
                    .isEqualTo("Error: User Not Authenticated (Required to provide Auth information)");
        }
    }

    @Test
    void displayValueObjectsAreSupported() {
        ObjectNode record = OBJECT_MAPPER.createObjectNode();
        record.putObject("state").put("display_value", "Resolved").put("value", "6");
        record.putObject("priority").putNull("display_value").put("value", "2");
        assertThat(ServiceNowUtils.text(record, "state", "-")).isEqualTo("Resolved");
        assertThat(ServiceNowUtils.text(record, "priority", "-")).isEqualTo("2");
        assertThat(ServiceNowUtils.text(record, "missing", "-")).isEqualTo("-");
    }

    @Test
    void clientReturnsRecordsAsDisplayValueMaps() throws Exception {
        ObjectNode record = incident("INC0010001", "Email server down", "In Progress", "1 - Critical");
        record.putObject("caller_id")
                .put("display_value", "Abel Tuter")
                .put("value", "62826bf03710200044e0bfc8bcbe5df1");
        record.putNull("close_notes");

        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(record), recorded)) {
            ServiceNowClient client =
                    ServiceNowClient.builder().baseUrl(server.baseUrl()).build();

            var records = client.queryRecords("incident", "active=true", null, 5);

            assertThat(records).hasSize(1);
            assertThat(records.get(0))
                    .containsEntry("number", "INC0010001")
                    .containsEntry("caller_id", "Abel Tuter")
                    .doesNotContainKey("close_notes");
            assertThat(recorded.get().query).doesNotContain("sysparm_fields");
        }
    }

    @Test
    void baseUrlWithoutSchemeDefaultsToHttps() {
        assertThat(ServiceNowUtils.normalizeBaseUrl("dev12345.service-now.com/").toString())
                .isEqualTo("https://dev12345.service-now.com");
        assertThat(ServiceNowUtils.normalizeBaseUrl("http://localhost:8080").toString())
                .isEqualTo("http://localhost:8080");
    }

    @Test
    void rejectsUnsafeTableName() {
        ServiceNowClient client =
                ServiceNowClient.builder().baseUrl("http://localhost").build();
        assertThatThrownBy(() -> client.queryRecords("incident/../sys_user", null, null, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getIncident_rejectsEncodedQueryInjectionWithoutCallingServiceNow() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(), recorded)) {
            ServiceNowIncidentTool tool = tool(server);

            assertThat(tool.getIncident("INC0010001^ORpriority=1"))
                    .isEqualTo("Error: Invalid record number: INC0010001^ORpriority=1");
            assertThat(tool.getIncident("INC0010001^NQactive=true")).startsWith("Error: Invalid record number");
            assertThat(tool.getIncident("INC 0010001")).startsWith("Error: Invalid record number");
            assertThat(recorded.get()).as("no request must reach ServiceNow").isNull();
        }
    }

    @Test
    void bearerTokenAuthenticationIsSent() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, resultOf(), recorded)) {
            ServiceNowIncidentTool tool = ServiceNowIncidentTool.builder()
                    .baseUrl(server.baseUrl())
                    .authentication(ServiceNowClient.Authentication.bearerToken("token-123"))
                    .build();

            tool.searchIncidents("active=true");

            assertThat(recorded.get().authorization).isEqualTo("Bearer token-123");
        }
    }

    @Test
    void invalidLimitsAreRejected() {
        ServiceNowClient client =
                ServiceNowClient.builder().baseUrl("http://localhost").build();

        assertThatThrownBy(() -> new ServiceNowIncidentTool(client, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxResults");
        assertThatThrownBy(() -> client.queryRecords("incident", null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void malformedResponsesAreReturnedAsToolText() throws Exception {
        AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        try (TestServer server = startServer(200, "<html>maintenance</html>", recorded)) {
            assertThat(tool(server).searchIncidents("active=true"))
                    .isEqualTo("Error: Failed to parse JSON response from ServiceNow");
        }
        try (TestServer server = startServer(200, "{\"status\":\"ok\"}", recorded)) {
            assertThat(tool(server).getIncident("INC0010001"))
                    .isEqualTo("Error: Unexpected ServiceNow response: missing 'result' array");
        }
    }

    private static TestServer startServer(
            int statusCode, String responseBody, AtomicReference<RecordedRequest> recorded) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        server.setExecutor(executor);
        server.createContext("/api/now/table/", exchange -> {
            RecordedRequest request = new RecordedRequest();
            request.method = exchange.getRequestMethod();
            request.path = exchange.getRequestURI().getPath();
            String rawQuery = exchange.getRequestURI().getRawQuery();
            request.query = rawQuery == null ? "" : URLDecoder.decode(rawQuery, StandardCharsets.UTF_8);
            request.authorization = exchange.getRequestHeaders().getFirst("Authorization");
            recorded.set(request);
            byte[] responseBytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusCode, responseBytes.length);
            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(responseBytes);
            }
        });
        server.start();
        return new TestServer(server, executor);
    }

    private record TestServer(HttpServer server, ExecutorService executor) implements AutoCloseable {

        private String baseUrl() {
            return "http://localhost:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static final class RecordedRequest {
        private String method;
        private String path;
        private String query;
        private String authorization;
    }
}
