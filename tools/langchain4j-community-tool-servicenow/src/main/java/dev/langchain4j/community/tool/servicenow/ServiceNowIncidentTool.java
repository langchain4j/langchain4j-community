package dev.langchain4j.community.tool.servicenow;

import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.http.client.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Agent-ready, read-only ServiceNow ITSM incident tool backed by {@link ServiceNowClient}.
 */
public final class ServiceNowIncidentTool {

    static final String INCIDENT_TABLE = "incident";
    static final int DEFAULT_MAX_RESULTS = 10;
    private static final int DESCRIPTION_LIMIT = 500;

    private static final List<String> SUMMARY_FIELDS = List.of(
            "number", "short_description", "state", "priority", "assigned_to", "assignment_group", "sys_updated_on");

    private static final List<String> DETAIL_FIELDS = List.of(
            "number",
            "short_description",
            "description",
            "state",
            "priority",
            "impact",
            "urgency",
            "category",
            "cmdb_ci",
            "caller_id",
            "assigned_to",
            "assignment_group",
            "opened_at",
            "sys_updated_on",
            "close_notes");

    private final ServiceNowClient client;
    private final int maxResults;

    public ServiceNowIncidentTool(ServiceNowClient client) {
        this(client, DEFAULT_MAX_RESULTS);
    }

    public ServiceNowIncidentTool(ServiceNowClient client, int maxResults) {
        this.client = ensureNotNull(client, "client must not be null");
        if (maxResults <= 0) {
            throw new IllegalArgumentException("maxResults must be greater than 0");
        }
        this.maxResults = maxResults;
    }

    public static Builder builder() {
        return new Builder();
    }

    @Tool("Get ServiceNow incident details by incident number.")
    public String getIncident(@P("Incident number, e.g. INC0010001") String number) {
        try {
            Map<String, String> incident = client.getRecordByNumber(INCIDENT_TABLE, number, DETAIL_FIELDS);
            if (incident == null) {
                return "Incident " + number + " not found.";
            }
            String description = ServiceNowUtils.truncate(
                    ServiceNowUtils.text(incident, "description", "(none)"), DESCRIPTION_LIMIT);
            return String.format(
                    "[%s] %s%n"
                            + "State: %s | Priority: %s | Impact: %s | Urgency: %s%n"
                            + "Category: %s | CI: %s | Caller: %s%n"
                            + "Assigned to: %s | Group: %s%n"
                            + "Opened: %s | Updated: %s%n"
                            + "Description: %s%n"
                            + "Close notes: %s",
                    ServiceNowUtils.text(incident, "number", "(unknown)"),
                    ServiceNowUtils.text(incident, "short_description", "(no short description)"),
                    ServiceNowUtils.text(incident, "state", "Unknown"),
                    ServiceNowUtils.text(incident, "priority", "Unspecified"),
                    ServiceNowUtils.text(incident, "impact", "-"),
                    ServiceNowUtils.text(incident, "urgency", "-"),
                    ServiceNowUtils.text(incident, "category", "-"),
                    ServiceNowUtils.text(incident, "cmdb_ci", "-"),
                    ServiceNowUtils.text(incident, "caller_id", "-"),
                    ServiceNowUtils.text(incident, "assigned_to", "Unassigned"),
                    ServiceNowUtils.text(incident, "assignment_group", "Unassigned"),
                    ServiceNowUtils.text(incident, "opened_at", "-"),
                    ServiceNowUtils.text(incident, "sys_updated_on", "-"),
                    description,
                    ServiceNowUtils.text(incident, "close_notes", "(none)"));
        } catch (RuntimeException e) {
            return ServiceNowUtils.formatError(e);
        }
    }

    @Tool("Search ServiceNow incidents with a ServiceNow encoded query, newest first. "
            + "Examples: 'active=true^priority=1', 'assignment_group.name=Network^state=2', "
            + "'short_descriptionLIKEemail'. Returns a limited number of results.")
    public String searchIncidents(@P("ServiceNow encoded query, without ORDERBY") String encodedQuery) {
        try {
            String query = (encodedQuery == null || encodedQuery.isBlank())
                    ? "ORDERBYDESCsys_updated_on"
                    : encodedQuery.trim() + "^ORDERBYDESCsys_updated_on";
            List<Map<String, String>> incidents =
                    client.queryRecords(INCIDENT_TABLE, query, SUMMARY_FIELDS, maxResults);
            if (incidents.isEmpty()) {
                return "No incidents found.";
            }
            StringBuilder sb = new StringBuilder();
            for (Map<String, String> incident : incidents) {
                if (!sb.isEmpty()) {
                    sb.append(System.lineSeparator());
                }
                sb.append(String.format(
                        "- [%s] %s (%s) | Priority: %s | Assigned to: %s | Group: %s | Updated: %s",
                        ServiceNowUtils.text(incident, "number", "(unknown)"),
                        ServiceNowUtils.text(incident, "short_description", "(no short description)"),
                        ServiceNowUtils.text(incident, "state", "Unknown"),
                        ServiceNowUtils.text(incident, "priority", "Unspecified"),
                        ServiceNowUtils.text(incident, "assigned_to", "Unassigned"),
                        ServiceNowUtils.text(incident, "assignment_group", "Unassigned"),
                        ServiceNowUtils.text(incident, "sys_updated_on", "-")));
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return ServiceNowUtils.formatError(e);
        }
    }

    public static final class Builder {
        private String baseUrl;
        private ServiceNowClient.Authentication authentication;
        private Duration timeout = Duration.ofSeconds(30);
        private HttpClient httpClient;
        private int maxResults = DEFAULT_MAX_RESULTS;

        private Builder() {}

        /**
         * Sets instance URL, e.g. {@code https://dev12345.service-now.com}.
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder authentication(ServiceNowClient.Authentication authentication) {
            this.authentication = authentication;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
            return this;
        }

        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
            return this;
        }

        /**
         * Max number of incidents returned by {@link #searchIncidents(String)}. Default 10.
         */
        public Builder maxResults(int maxResults) {
            this.maxResults = maxResults;
            return this;
        }

        public ServiceNowIncidentTool build() {
            ServiceNowClient.Builder clientBuilder = ServiceNowClient.builder()
                    .baseUrl(baseUrl)
                    .authentication(authentication)
                    .timeout(timeout);
            if (httpClient != null) {
                clientBuilder.httpClient(httpClient);
            }
            return new ServiceNowIncidentTool(clientBuilder.build(), maxResults);
        }
    }
}
