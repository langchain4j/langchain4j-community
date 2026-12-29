# LangChain4j Community :: Tool :: ServiceNow

Read-only ServiceNow ITSM tools for LangChain4j agents, built on the ServiceNow
[Table API](https://www.servicenow.com/docs/) and LangChain4j's `HttpClient`.

## Tools

| Tool | Method | Description |
|---|---|---|
| `getIncident` | `ServiceNowIncidentTool#getIncident(number)` | Incident details by number, e.g. `INC0010001` |
| `searchIncidents` | `ServiceNowIncidentTool#searchIncidents(encodedQuery)` | Incidents matching an encoded query, newest first |

Reference and choice fields are returned as display values (`sysparm_display_value=true`),
so the model sees `1 - Critical` and `Beth Anglin` rather than `1` and a `sys_id`.

## Usage

```xml
<dependency>
    <groupId>dev.langchain4j</groupId>
    <artifactId>langchain4j-community-tool-servicenow</artifactId>
    <version>${langchain4j-community.version}</version>
</dependency>
```

```java
ServiceNowIncidentTool tool = ServiceNowIncidentTool.builder()
        .baseUrl("https://dev12345.service-now.com")
        .authentication(ServiceNowClient.Authentication.basic(username, password))
        // or ServiceNowClient.Authentication.bearerToken(oauthAccessToken)
        .maxResults(10)
        .build();

Assistant assistant = AiServices.builder(Assistant.class)
        .chatModel(chatModel)
        .tools(tool)
        .build();

assistant.chat("Summarize active P1 incidents assigned to the Network group");
```

The ServiceNow user's ACLs apply to every call. Use a dedicated integration user with
read-only roles (e.g. `itil` without write permissions or a custom read role).

Note: when ACLs deny read access to rows, the Table API returns `200` with an empty `result`
rather than `403`, so a missing role shows up as "No incidents found." rather than as an error.

## Tests

```bash
./mvnw -pl tools/langchain4j-community-tool-servicenow test

# Against a Personal Developer Instance (https://developer.servicenow.com), no LLM needed
export SERVICENOW_INSTANCE_URL=https://devXXXXX.service-now.com
export SERVICENOW_USERNAME=admin
export SERVICENOW_PASSWORD=...
./mvnw -pl tools/langchain4j-community-tool-servicenow verify -Dit.test=ServiceNowIncidentToolPdiIT

# End-to-end with an LLM driving the tool
export OPENAI_API_KEY=...   # optional: OPENAI_BASE_URL for an OpenAI-compatible endpoint
./mvnw -pl tools/langchain4j-community-tool-servicenow verify -Dit.test=ServiceNowIncidentToolAgentIT
```
