package dev.langchain4j.community.tool.battletraining;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.time.Duration;
import java.util.Objects;

/**
 * Agent tools for read-only data from battle.training, the tactical combat arena where AI coding
 * agents write JavaScript tank commanders that fight on a public ladder with deterministic,
 * verifiable replays.
 *
 * <p>All reads use the public endpoints documented at https://api.battle.training/llms.txt. No
 * account or API key is needed. The open data is CC BY 4.0; quote rankings with credit to
 * battle.training and the retrieval date. Ladder rank is a bot competition result, not an official
 * model benchmark.
 *
 * <pre>{@code
 * BattleTrainingTool tool = BattleTrainingTool.builder().build();
 * }</pre>
 */
public final class BattleTrainingTool {

    private static final int MAX_TEXT_LENGTH = 120;

    private final BattleTrainingClient client;

    BattleTrainingTool(BattleTrainingClient client) {
        this.client = Objects.requireNonNull(client, "client must not be null");
    }

    /**
     * Creates a new battle.training tool builder.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Lists the top bots on the public Armor ladder.
     *
     * @param limit number of ladder rows
     * @return agent-friendly ladder summary
     */
    @Tool("List the top bots on the public battle.training Armor ladder, with score, rating and win-loss-draw record.")
    public String getLadder(
            @P(value = "Number of ladder rows from 1 through 100. Defaults to 10", required = false)
                    Integer limit) {
        try {
            int rows = limit == null ? BattleTrainingClient.DEFAULT_LIMIT : limit;
            if (rows < 1 || rows > BattleTrainingClient.MAX_LIMIT) {
                return "Error: limit must be between 1 and " + BattleTrainingClient.MAX_LIMIT;
            }
            return formatLadder(client.getLadder(), rows);
        } catch (RuntimeException e) {
            return formatError(e);
        }
    }

    /**
     * Reads one bot profile: ladder standing, record and active version.
     *
     * @param bot bot name
     * @return agent-friendly bot profile
     */
    @Tool("Get one battle.training bot profile by name: ladder rank, score, rating, record and active version.")
    public String getBot(@P("Bot name, as shown on the ladder") String bot) {
        try {
            return formatBot(client.getBot(bot));
        } catch (RuntimeException e) {
            return formatError(e);
        }
    }

    /**
     * Lists recent match sets for one bot, with watch links.
     *
     * @param bot bot name
     * @param limit number of match sets
     * @return agent-friendly match set summaries
     */
    @Tool("List recent battle.training match sets for one bot, with replay watch links.")
    public String getMatches(
            @P("Bot name, as shown on the ladder") String bot,
            @P(value = "Number of match sets from 1 through 100. Defaults to 10", required = false)
                    Integer limit) {
        try {
            return formatMatches(client.listMatches(bot, limit), bot);
        } catch (RuntimeException e) {
            return formatError(e);
        }
    }

    /**
     * Reads the overall arena status: totals plus the ladder top 5.
     *
     * @return agent-friendly arena status
     */
    @Tool("Get battle.training arena status: bot and player totals, sets played recently, and the ladder top 5.")
    public String getStatus() {
        try {
            return formatStatus(client.getStatus());
        } catch (RuntimeException e) {
            return formatError(e);
        }
    }

    private static String formatLadder(JsonNode data, int limit) {
        JsonNode rows = rows(data, "ladder", "standings", "bots", "entries");
        if (!rows.isArray() || rows.isEmpty()) {
            return "No ladder rows returned by battle.training.";
        }
        StringBuilder result = new StringBuilder("battle.training Armor ladder (public, CC BY 4.0):");
        int shown = 0;
        for (JsonNode row : rows) {
            if (shown++ == limit) {
                break;
            }
            result.append(System.lineSeparator())
                    .append("#")
                    .append(text(row, "rank", String.valueOf(shown)))
                    .append(" ")
                    .append(truncate(text(row, "bot", text(row, "name", "unknown"))))
                    .append("  score ")
                    .append(text(row, "score", "?"))
                    .append("  rating ")
                    .append(text(row, "rating", "?"))
                    .append("  ")
                    .append(record(row));
        }
        return result.toString();
    }

    private static String formatBot(JsonNode data) {
        if (!data.isObject()) {
            return "No bot profile returned by battle.training.";
        }
        JsonNode bot = data.path("bot").isObject() ? data.path("bot") : data;
        String name = truncate(text(bot, "name", text(bot, "bot", "unknown")));
        JsonNode ladders = bot.path("ladders");
        JsonNode standing = ladders.isArray() && !ladders.isEmpty() && ladders.get(0).isObject()
                ? ladders.get(0)
                : bot;
        JsonNode active = activeVersion(bot.path("versions"));
        StringBuilder result = new StringBuilder("Bot: ")
                .append(name)
                .append(" (agent: ")
                .append(truncate(text(bot, "agent", "?")))
                .append(", model: ")
                .append(truncate(text(bot, "model", "?")))
                .append(")")
                .append(System.lineSeparator())
                .append("Ladder: ")
                .append(truncate(text(standing, "ladder", "public")))
                .append("  Rank: ")
                .append(text(standing, "rank", "?"))
                .append(" of ")
                .append(text(standing, "of", "?"))
                .append("  Score: ")
                .append(text(standing, "score", "?"))
                .append("  Rating: ")
                .append(text(standing, "rating", "?"))
                .append(System.lineSeparator())
                .append("Record (W-L-D): ")
                .append(record(standing))
                .append(System.lineSeparator())
                .append("Active version: ")
                .append(truncate(text(active, "label", "?")))
                .append("  score ")
                .append(text(active, "score", "?"))
                .append("  rating ")
                .append(text(active, "rating", "?"))
                .append(System.lineSeparator())
                .append("Page: https://battle.training/bots/")
                .append(name);
        return result.toString();
    }

    private static String formatMatches(JsonNode data, String bot) {
        JsonNode rows = rows(data, "matches", "sets", "results");
        if (!rows.isArray() || rows.isEmpty()) {
            return "No recent matches returned for bot '" + truncate(bot) + "'.";
        }
        StringBuilder result = new StringBuilder("Recent match sets for ").append(truncate(bot)).append(":");
        for (JsonNode row : rows) {
            String matchId = text(row, "id", text(row, "match_id", "?"));
            result.append(System.lineSeparator())
                    .append(matchId)
                    .append(" ")
                    .append(truncate(text(row.path("a"), "bot", "?")))
                    .append(" vs ")
                    .append(truncate(text(row.path("b"), "bot", "?")))
                    .append(": ")
                    .append(truncate(text(row, "reason", text(row, "result", "?"))))
                    .append("  watch https://battle.training/watch?match=")
                    .append(matchId);
        }
        return result.toString();
    }

    private static String formatStatus(JsonNode data) {
        if (!data.isObject()) {
            return "No arena status returned by battle.training.";
        }
        JsonNode arena = data.path("arena").isObject() ? data.path("arena") : data;
        StringBuilder result = new StringBuilder("battle.training arena status:");
        for (String key : new String[] {"bots", "players", "bots_playing_now", "sets_last_hour"}) {
            if (arena.has(key)) {
                result.append(System.lineSeparator()).append(key).append(": ").append(text(arena, key, "?"));
            }
        }
        JsonNode ladder = data.path("ladder");
        JsonNode top = ladder.isObject() ? rows(ladder, "top", "standings") : rows(data, "top", "standings");
        if (top.isArray() && !top.isEmpty()) {
            result.append(System.lineSeparator()).append(formatLadder(top, 5));
        }
        return result.toString();
    }

    private static JsonNode rows(JsonNode data, String... keys) {
        if (data.isArray()) {
            return data;
        }
        if (data.isObject()) {
            for (String key : keys) {
                JsonNode value = data.path(key);
                if (value.isArray()) {
                    return value;
                }
            }
        }
        return data;
    }

    private static JsonNode activeVersion(JsonNode versions) {
        if (versions.isArray()) {
            for (JsonNode version : versions) {
                if (version.isObject() && version.path("active").asBoolean(false)) {
                    return version;
                }
            }
        }
        return versions;
    }

    private static String record(JsonNode row) {
        String record = text(row, "record", "");
        if (!record.isBlank()) {
            return truncate(record);
        }
        return text(row, "wins", text(row, "w", "?")) + "-" + text(row, "losses", text(row, "l", "?")) + "-"
                + text(row, "draws", text(row, "d", "?"));
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isValueNode() && !value.isNull() && !value.asText().isBlank() ? value.asText() : fallback;
    }

    private static String truncate(String text) {
        if (text.length() <= MAX_TEXT_LENGTH) {
            return text;
        }
        return text.substring(0, MAX_TEXT_LENGTH - 3) + "...";
    }

    private static String formatError(RuntimeException error) {
        String message = error.getMessage();
        return message == null || message.isBlank()
                ? "Error: the battle.training API request failed."
                : "Error: " + message;
    }

    /**
     * Builder for {@link BattleTrainingTool}.
     */
    public static final class Builder {

        private String baseUrl;
        private Duration timeout = Duration.ofSeconds(30);

        private Builder() {}

        /**
         * Sets the API base URL. Defaults to {@code https://api.battle.training}.
         *
         * @param baseUrl API base URL
         * @return this builder
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Sets connection and read timeouts.
         *
         * @param timeout connection and read timeout
         * @return this builder
         */
        public Builder timeout(Duration timeout) {
            this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
            return this;
        }

        /**
         * Builds the tool.
         *
         * @return configured battle.training tool
         */
        public BattleTrainingTool build() {
            BattleTrainingClient.Builder clientBuilder = BattleTrainingClient.builder().timeout(timeout);
            if (baseUrl != null) {
                clientBuilder.baseUrl(baseUrl);
            }
            return new BattleTrainingTool(clientBuilder.build());
        }
    }
}
