package dev.langchain4j.community.tool.servicenow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Calls the tool directly (no LLM) against a real ServiceNow instance, e.g. a Personal Developer Instance
 * with its demo data.
 * <p>
 * Required env vars: SERVICENOW_INSTANCE_URL, SERVICENOW_USERNAME, SERVICENOW_PASSWORD.
 */
@EnabledIfEnvironmentVariable(named = "SERVICENOW_INSTANCE_URL", matches = ".+")
class ServiceNowIncidentToolPdiIT {

    private static final String INSTANCE_URL = System.getenv("SERVICENOW_INSTANCE_URL");

    private static ServiceNowClient.Authentication auth() {
        return ServiceNowClient.Authentication.basic(
                System.getenv("SERVICENOW_USERNAME"), System.getenv("SERVICENOW_PASSWORD"));
    }

    private final ServiceNowClient client = ServiceNowClient.builder()
            .baseUrl(INSTANCE_URL)
            .authentication(auth())
            .build();

    private final ServiceNowIncidentTool tool = new ServiceNowIncidentTool(client, 5);

    @Test
    void client_returns_display_values() {
        List<Map<String, String>> records =
                client.queryRecords("incident", "", List.of("number", "state", "priority", "caller_id"), 3);

        assertThat(records).isNotEmpty().hasSizeLessThanOrEqualTo(3);
        assertThat(records.get(0).get("number")).startsWith("INC");
        // display values, not choice values / sys_ids
        assertThat(records.get(0).get("state")).isNotBlank().doesNotMatch("\\d+");
    }

    @Test
    void search_and_get_incident() {
        String search = tool.searchIncidents("");
        assertThat(search).startsWith("- [INC");
        assertThat(search.lines().count()).isBetween(1L, 5L);

        String number = search.substring(search.indexOf('[') + 1, search.indexOf(']'));
        String details = tool.getIncident(number);
        assertThat(details).startsWith("[" + number + "]").contains("State:", "Priority:", "Description:");
    }

    @Test
    void encoded_query_is_applied() {
        String result = tool.searchIncidents("active=true^priority=1");
        if (!result.equals("No incidents found.")) {
            assertThat(result.lines()).allSatisfy(line -> assertThat(line).contains("Priority: 1 - Critical"));
        }
    }

    @Test
    void unknown_number_and_bad_credentials() {
        assertThat(tool.getIncident("INC9999999")).isEqualTo("Incident INC9999999 not found.");

        ServiceNowIncidentTool badTool = ServiceNowIncidentTool.builder()
                .baseUrl(INSTANCE_URL)
                .authentication(ServiceNowClient.Authentication.basic("no-such-user", "wrong-password"))
                .build();
        assertThat(badTool.searchIncidents("active=true")).startsWith("Error:");
    }
}
