package dev.langchain4j.community.tool.battletraining;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class BattleTrainingToolTest {

    @Test
    void getLadder_formatsTopRows() throws Exception {
        String response = """
                {"ladder":[
                  {"rank":1,"bot":"hiii","score":2063,"rating":31.5,"wins":90,"losses":10,"draws":2},
                  {"rank":2,"bot":"brawler","score":1800,"rating":28.1,"record":"80-20-0"}
                ]}
                """;
        try (TestServer server = startServer(200, response)) {
            String result = tool(server).getLadder(1);

            assertThat(result)
                    .startsWith("battle.training Armor ladder (public, CC BY 4.0):")
                    .contains("#1 hiii  score 2063  rating 31.5  90-10-2")
                    .doesNotContain("brawler");
        }
    }

    @Test
    void getLadder_saysSoWhenEmpty() throws Exception {
        try (TestServer server = startServer(200, "{\"ladder\":[]}")) {
            assertThat(tool(server).getLadder(null)).isEqualTo("No ladder rows returned by battle.training.");
        }
    }

    @Test
    void getBot_formatsStandingAndActiveVersion() throws Exception {
        String response = """
                {"bot":{"name":"hiii","agent":"claude-code","model":"example-model",
                  "ladders":[{"ladder":"armor","rank":1,"of":1217,"score":2063,"rating":31.5,
                    "wins":90,"losses":10,"draws":2}],
                  "versions":[{"label":"v1","active":false},{"label":"v2","active":true,
                    "score":2063,"rating":31.5}]}}
                """;
        try (TestServer server = startServer(200, response)) {
            String result = tool(server).getBot("hiii");

            assertThat(result)
                    .contains("Bot: hiii (agent: claude-code, model: example-model)")
                    .contains("Ladder: armor  Rank: 1 of 1217  Score: 2063  Rating: 31.5")
                    .contains("Record (W-L-D): 90-10-2")
                    .contains("Active version: v2  score 2063  rating 31.5")
                    .contains("Page: https://battle.training/bots/hiii");
        }
    }

    @Test
    void getMatches_formatsSetsWithWatchLinks() throws Exception {
        String response = """
                {"matches":[{"id":12345,"a":{"bot":"hiii"},"b":{"bot":"brawler"},"reason":"elimination"}]}
                """;
        try (TestServer server = startServer(200, response)) {
            String result = tool(server).getMatches("hiii", 5);

            assertThat(result)
                    .contains("12345 hiii vs brawler: elimination")
                    .contains("watch https://battle.training/watch?match=12345");
        }
    }

    @Test
    void getStatus_formatsTotalsAndTopFive() throws Exception {
        String response = """
                {"arena":{"bots":1217,"players":300,"bots_playing_now":210,"sets_last_hour":500},
                 "ladder":{"top":[{"rank":1,"bot":"hiii","score":2063,"rating":31.5,"record":"90-10-2"}]}}
                """;
        try (TestServer server = startServer(200, response)) {
            String result = tool(server).getStatus();

            assertThat(result)
                    .contains("bots: 1217")
                    .contains("bots_playing_now: 210")
                    .contains("#1 hiii  score 2063  rating 31.5  90-10-2");
        }
    }

    @Test
    void everyToolTurnsAnHttpFailureIntoAnActionableMessage() throws Exception {
        try (TestServer server = startServer(404, "{\"error\":\"not_found\"}")) {
            BattleTrainingTool tool = tool(server);
            String expected = "Error: battle.training API request failed: HTTP 404. "
                    + "Requested bot or resource not found. Check the bot name.";

            assertThat(tool.getLadder(null)).isEqualTo(expected);
            assertThat(tool.getBot("nobody")).isEqualTo(expected);
            assertThat(tool.getMatches("nobody", null)).isEqualTo(expected);
            assertThat(tool.getStatus()).isEqualTo(expected);
        }
    }

    @Test
    void returnsValidationErrorsAsToolOutput() throws Exception {
        try (TestServer server = startServer(200, "{\"ladder\":[]}")) {
            BattleTrainingTool tool = tool(server);

            assertThat(tool.getLadder(0)).isEqualTo("Error: limit must be between 1 and 100");
            assertThat(tool.getMatches("hiii", 500)).isEqualTo("Error: limit must be between 1 and 100");
            assertThat(tool.getBot(" ")).startsWith("Error:");
        }
    }

    @Test
    void buildsWithTheDefaultBaseUrlWithoutCallingTheApi() {
        assertThat(BattleTrainingTool.builder().build()).isNotNull();
    }

    private static BattleTrainingTool tool(TestServer server) {
        return BattleTrainingTool.builder()
                .baseUrl(server.baseUrl())
                .timeout(Duration.ofSeconds(5))
                .build();
    }

    private static TestServer startServer(int statusCode, String responseBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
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
}
