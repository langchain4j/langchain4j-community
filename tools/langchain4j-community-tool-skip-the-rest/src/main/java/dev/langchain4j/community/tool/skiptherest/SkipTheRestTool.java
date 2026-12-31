package dev.langchain4j.community.tool.skiptherest;

import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Agent tools for the public <a href="https://skiptherest.com/api">Skip The Rest</a> API: which online business
 * software (booking, CRM, help desk, invoicing and more) fits a team, and what it costs for a number of people.
 *
 * <p>Every price comes with the page of the software's maker that shows it and the day it was last seen there.
 * Prices are in the currency the maker asks and are never converted.
 *
 * <p>The API needs no key and no account. It takes 120 requests a minute from one address. Its spec is at
 * {@code https://skiptherest.com/api/openapi.json}.
 *
 * <pre>{@code
 * SkipTheRestTool tool = SkipTheRestTool.builder().build();
 * }</pre>
 */
public final class SkipTheRestTool {

    private static final int MAX_NAMES = 10;

    private final SkipTheRestClient client;

    SkipTheRestTool(SkipTheRestClient client) {
        this.client = ensureNotNull(client, "client");
    }

    /**
     * Creates a new builder.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Lists the kinds of software that can be searched and compared.
     *
     * @return one line per kind
     */
    @Tool("List the kinds of online business software that can be searched and compared, "
            + "with how many tools are known of each.")
    public String listSoftwareKinds() {
        return answer(() -> formatKinds(client.kinds()));
    }

    /**
     * Finds up to three tools that fit a need.
     *
     * @param need what the software has to do
     * @param people number of people who will use it
     * @return the pick and up to two others, each with its price and source
     */
    @Tool("Find online business software that fits a need, a number of people and a budget. Returns up to three tools, "
            + "best fit first, each with its price for that team, what it lacks, and the maker's page that shows "
            + "the price with the day it was seen there. Pass that page and day on with a price.")
    public String findSoftware(
            @P(
                            name = "need",
                            value = "What the software has to do, in plain words, with the budget if there is one, "
                                    + "like: send invoices, under $50 a month")
                    String need,
            @P(name = "people", value = "Number of people who will use it. Leave empty if unknown", required = false)
                    Integer people) {
        return answer(() -> formatFound(client.find(need, people)));
    }

    /**
     * Reads what one tool costs for a number of people.
     *
     * @param tool the tool's name or the address of its site
     * @param people number of people who will use it
     * @return the price, how it is made up, and its source
     */
    @Tool("Get what one named online tool costs for a number of people: the plan it takes, how the sum is made, "
            + "and the maker's page that shows the price with the day it was seen there. "
            + "Pass that page and day on with the price.")
    public String getSoftwareCost(
            @P(name = "tool", value = "The tool's name or the address of its site, like Calendly") String tool,
            @P(name = "people", value = "Number of people who will use it, 1 or more") Integer people) {
        return answer(() -> formatCost(client.cost(tool, people)));
    }

    /**
     * Puts two to four tools of one kind beside each other.
     *
     * @param tools the tools' names
     * @param people number of people who will use it
     * @return each tool's price, and who should take or leave it
     */
    @Tool("Compare two to four named online tools of the same kind for a number of people: "
            + "what each costs, who should take it and who should leave it.")
    public String compareSoftware(
            @P(name = "tools", value = "Two to four names, like [\"Calendly\", \"Acuity Scheduling\"]")
                    List<String> tools,
            @P(name = "people", value = "Number of people who will use it. Leave empty if unknown", required = false)
                    Integer people) {
        return answer(() -> formatCompared(client.compare(tools, people)));
    }

    /** A model can act on a reason and not on an exception, so every failure comes back as text. */
    private static String answer(Supplier<String> call) {
        try {
            return call.get();
        } catch (SkipTheRestClientException e) {
            return "Error: Skip The Rest API request failed: " + sentence(e.getMessage())
                    + (e.statusCode() == 404 ? " Call listSoftwareKinds to see what is covered." : "");
        } catch (IllegalArgumentException e) {
            return "Error: " + sentence(e.getMessage());
        }
    }

    private static String formatKinds(JsonNode response) {
        JsonNode kinds = list(response, "kinds");
        if (kinds.isEmpty()) {
            return "No kinds of software found.";
        }
        List<String> lines = new ArrayList<>();
        for (JsonNode kind : kinds) {
            JsonNode count = kind.path("tools");
            lines.add("- " + required(kind, "name")
                    + (count.isIntegralNumber() ? " (" + plural(count.asLong(), "tool") + ")" : "")
                    + optional(": ", kind, "is"));
        }
        return lines(lines);
    }

    private static String formatFound(JsonNode response) {
        List<String> lines = new ArrayList<>();
        // "says" alone means that the need was not understood, or is no question about software
        lines.add(required(response, "says") + optional(" ", response, "answer"));
        if (response.has("first")) {
            int place = 0;
            for (JsonNode tool : list(response, "first")) {
                place++;
                lines.add(place + ". " + formatTool(tool)
                        + (tool.path("surely_fits").asBoolean(true) ? "" : " It is not certain that it fits.")
                        + optional(" ", tool, "over_the_first")
                        + texts(" Lacks: ", tool, "checks_failed"));
            }
        }
        addNames(lines, "Also fit: ", response, "others_that_fit");
        addNames(lines, "May fit, not enough is known: ", response, "others_that_may_fit");
        for (JsonNode tool : response.path("nearest_that_dont_fit")) {
            if (lines.size() > MAX_NAMES) {
                break;
            }
            lines.add("Doesn't fit: " + required(tool, "name") + "." + texts(" ", tool, "why"));
        }
        return lines(lines);
    }

    private static String formatCost(JsonNode response) {
        List<String> lines = new ArrayList<>();
        lines.add(formatTool(response) + optional(" This is for ", response, "for", "."));
        for (JsonNode other : response.path("with_more_or_less")) {
            lines.add("- For " + required(other, "for") + ": " + required(other, "costs")
                    + optional(" (", other, "plan", ")"));
        }
        return lines(lines);
    }

    private static String formatCompared(JsonNode response) {
        List<String> lines = new ArrayList<>();
        lines.add("Compared" + optional(" for ", response, "for") + ":");
        for (JsonNode tool : list(response, "tools")) {
            lines.add("- " + formatTool(tool)
                    + texts(" Take it if ", tool, "take_it_if")
                    + texts(" Leave it if ", tool, "leave_it_if"));
        }
        return lines(lines);
    }

    /** One tool with its price, how the price is made up, where and when it was seen, and its page. */
    private static String formatTool(JsonNode tool) {
        StringBuilder line = new StringBuilder(required(tool, "name")).append(": ");
        JsonNode costs = tool.path("costs");
        if (costs.path("says").asText("").isBlank()) {
            line.append("no price found.");
        } else {
            line.append(costs.path("says").asText());
            line.append(optional(" on the plan ", costs, "plan")).append('.');
            String how = withoutPlan(
                    costs.path("how").asText("").trim(),
                    costs.path("plan").asText("").trim());
            if (!how.isEmpty()) {
                line.append(' ').append(sentence(how));
            }
            for (JsonNode source : costs.path("seen_at")) {
                line.append(" Source: ")
                        .append(required(source, "page"))
                        .append(optional(" (seen ", source, "seen", ")"))
                        .append('.');
                break;
            }
        }
        return line.append(optional(" About the tool: ", tool, "is"))
                .append(optional(" More: ", tool, "page"))
                .toString();
    }

    /** A free plan is explained by its name alone, which stands in front of it already. */
    private static String withoutPlan(String how, String plan) {
        String name = plan + ".";
        return !plan.isEmpty() && how.startsWith(name)
                ? how.substring(name.length()).trim()
                : how;
    }

    private static void addNames(List<String> lines, String label, JsonNode response, String field) {
        List<String> names = new ArrayList<>();
        for (JsonNode tool : response.path(field)) {
            names.add(required(tool, "name"));
        }
        if (names.isEmpty()) {
            return;
        }
        int more = names.size() - MAX_NAMES;
        lines.add(label + String.join(", ", names.subList(0, Math.min(names.size(), MAX_NAMES)))
                + (more > 0 ? " and " + more + " more" : "") + ".");
    }

    /** The texts of a list field, joined to one sentence. An entry is a text, or an object that says it. */
    private static String texts(String label, JsonNode node, String field) {
        List<String> texts = new ArrayList<>();
        for (JsonNode entry : node.path(field)) {
            String text = entry.isObject() ? entry.path("says").asText("") : entry.asText("");
            if (!text.isBlank()) {
                texts.add(text.trim());
            }
        }
        return texts.isEmpty() ? "" : label + sentence(String.join("; ", texts));
    }

    private static String optional(String before, JsonNode node, String field) {
        return optional(before, node, field, "");
    }

    private static String optional(String before, JsonNode node, String field, String after) {
        String text = node.path(field).asText("");
        return text.isBlank() ? "" : before + text.trim() + after;
    }

    private static String required(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw unexpected(field);
        }
        return value.asText().trim();
    }

    private static JsonNode list(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray()) {
            throw unexpected(field);
        }
        return value;
    }

    private static SkipTheRestClientException unexpected(String field) {
        return new SkipTheRestClientException("the answer has an unexpected shape, \"" + field + "\" is missing");
    }

    private static String plural(long count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }

    private static String sentence(String text) {
        return text.endsWith(".") ? text : text + ".";
    }

    private static String lines(List<String> lines) {
        return String.join(System.lineSeparator(), lines);
    }

    /**
     * Builder for {@link SkipTheRestTool}.
     */
    public static final class Builder {

        private String baseUrl = SkipTheRestClient.DEFAULT_BASE_URL;
        private Duration timeout = Duration.ofSeconds(30);

        private Builder() {}

        /**
         * Sets the API base URL. Defaults to {@code https://skiptherest.com/api}.
         *
         * @param baseUrl the base URL
         * @return this builder
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Sets the connection and read timeouts. Defaults to 30 seconds.
         *
         * @param timeout the timeout
         * @return this builder
         */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * Builds the tool.
         *
         * @return the tool
         */
        public SkipTheRestTool build() {
            return new SkipTheRestTool(new SkipTheRestClient(baseUrl, timeout));
        }
    }
}
