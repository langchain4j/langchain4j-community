package dev.langchain4j.community.tool.skiptherest;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class SkipTheRestToolTest {

    private static final String COST = """
            {"tool":"planner","name":"Planner","page":"https://skiptherest.com/tools/planner?people=5","for":"5 people",
             "costs":{"says":"$60 a month, or $600 for a year at once","a_month":60,"currency":"usd","plan":"Standard",
              "how":"Standard: 5 people at $12 a month. Or $600 if you pay for a year at once, which saves you $120.",
              "seen_at":[{"page":"https://planner.example/pricing","words":"Standard $12 /seat/mo","seen":"2026-12-27"},
                         {"page":"https://planner.example/help","words":"six calendars","seen":"2026-12-26"}]},
             "with_more_or_less":[{"for":"1 person","costs":"free","plan":"Free"},
                                  {"for":"20 people","costs":"$240 a month"}]}
            """;

    private static final String FOUND = """
            {"says":"Of 20 booking tools here 2 fit 6 people.","answer":"Take Square: it is free for 6 people.",
             "first":[{"name":"Square","page":"https://skiptherest.com/tools/square","surely_fits":true,
                       "is":"Booking tool that is free for a whole team.",
                       "costs":{"says":"free","plan":"Free","how":"Free. In it: 50 bookings a month.",
                                "seen_at":[{"page":"https://square.example/pricing","seen":"2026-12-24"}]},
                       "checks_failed":["Money back","Poll for a date"]},
                      {"name":"Super","surely_fits":false,"over_the_first":"This price includes group bookings.",
                       "costs":{"says":"$9 a month","plan":"Paid","how":"Paid at $9 a month."}}],
             "others_that_fit":[{"name":"Tidy"},{"name":"Cal"}],
             "others_that_may_fit":[{"name":"Vague"}],
             "nearest_that_dont_fit":[{"name":"Big","why":["It costs $97 a month, and your budget is $5 a month."]},
                                      {"name":"Bigger","why":[{"says":"It needs the Professional plan"}]}]}
            """;

    @Test
    void namesTheParametersAndMarksTheOptionalOnes() {
        Map<String, ToolSpecification> specifications =
                ToolSpecifications.toolSpecificationsFrom(SkipTheRestTool.class).stream()
                        .collect(toMap(ToolSpecification::name, specification -> specification));

        assertThat(specifications)
                .containsOnlyKeys("listSoftwareKinds", "findSoftware", "getSoftwareCost", "compareSoftware");
        assertThat(specifications.get("findSoftware").parameters().properties()).containsOnlyKeys("need", "people");
        assertThat(specifications.get("findSoftware").parameters().required()).containsExactly("need");
        assertThat(specifications.get("getSoftwareCost").parameters().required())
                .containsExactlyInAnyOrder("tool", "people");
        assertThat(specifications.get("compareSoftware").parameters().required())
                .containsExactly("tools");
    }

    @Test
    void getSoftwareCost_givesThePriceHowItIsMadeAndItsSource() throws Exception {
        try (TestServer server = new TestServer(200, COST)) {
            String result = server.tool().getSoftwareCost("Planner & Co", 5);

            assertThat(server.requested()).isEqualTo("/cost?tool=Planner+%26+Co&people=5");
            assertThat(result.lines())
                    .containsExactly(
                            "Planner: $60 a month, or $600 for a year at once on the plan Standard. "
                                    + "Standard: 5 people at $12 a month. Or $600 if you pay for a year at once, "
                                    + "which saves you $120. "
                                    + "Source: https://planner.example/pricing (seen 2026-12-27). "
                                    + "More: https://skiptherest.com/tools/planner?people=5 This is for 5 people.",
                            "- For 1 person: free (Free)",
                            "- For 20 people: $240 a month");
        }
    }

    @Test
    void getSoftwareCost_saysSoWhenThereIsNoPrice() throws Exception {
        try (TestServer server = new TestServer(200, "{\"name\":\"Quiet\",\"costs\":null}")) {
            assertThat(server.tool().getSoftwareCost("Quiet", 500)).isEqualTo("Quiet: no price found.");
        }
    }

    @Test
    void findSoftware_givesThePickTheOthersAndWhatDoesNotFit() throws Exception {
        try (TestServer server = new TestServer(200, FOUND)) {
            String result = server.tool().findSoftware(" booking for a salon ", 6);

            assertThat(server.requested()).isEqualTo("/find?words=booking+for+a+salon&people=6");
            assertThat(result.lines())
                    .containsExactly(
                            "Of 20 booking tools here 2 fit 6 people. Take Square: it is free for 6 people.",
                            "1. Square: free on the plan Free. In it: 50 bookings a month. "
                                    + "Source: https://square.example/pricing (seen 2026-12-24). "
                                    + "About the tool: Booking tool that is free for a whole team. "
                                    + "More: https://skiptherest.com/tools/square Lacks: Money back; Poll for a date.",
                            "2. Super: $9 a month on the plan Paid. Paid at $9 a month. It is not certain that it fits. "
                                    + "This price includes group bookings.",
                            "Also fit: Tidy, Cal.",
                            "May fit, not enough is known: Vague.",
                            "Doesn't fit: Big. It costs $97 a month, and your budget is $5 a month.",
                            "Doesn't fit: Bigger. It needs the Professional plan.");
        }
    }

    @Test
    void findSoftware_leavesOutUnknownPeopleAndPassesOnAnAnswerWithoutTools() throws Exception {
        try (TestServer server = new TestServer(200, "{\"says\":\"We only look things up.\"}")) {
            assertThat(server.tool().findSoftware("make coffee", null)).isEqualTo("We only look things up.");
            assertThat(server.requested()).isEqualTo("/find?words=make+coffee");
        }
    }

    @Test
    void compareSoftware_givesWhoShouldTakeAndLeaveEach() throws Exception {
        String body = """
                {"for":"5 people","tools":[
                 {"name":"A","costs":{"says":"$34 a month","plan":"Standard"},
                  "take_it_if":["you want deposits"],"leave_it_if":["you work alone","you want your own address"]},
                 {"name":"B","costs":{"says":"$114.99 a month"}}]}
                """;
        try (TestServer server = new TestServer(200, body)) {
            String result = server.tool().compareSoftware(List.of("A", " B "), 5);

            assertThat(server.requested()).isEqualTo("/compare?tools=A%2CB&people=5");
            assertThat(result.lines())
                    .containsExactly(
                            "Compared for 5 people:",
                            "- A: $34 a month on the plan Standard. Take it if you want deposits. "
                                    + "Leave it if you work alone; you want your own address.",
                            "- B: $114.99 a month.");
        }
    }

    @Test
    void listSoftwareKinds_givesOneLinePerKind() throws Exception {
        String body = """
                {"kinds":[{"name":"CRM for small teams","tools":20,"is":"Keep every customer in one place."},
                          {"name":"Forms","tools":1}]}
                """;
        try (TestServer server = new TestServer(200, body)) {
            assertThat(server.tool().listSoftwareKinds().lines())
                    .containsExactly(
                            "- CRM for small teams (20 tools): Keep every customer in one place.", "- Forms (1 tool)");
            assertThat(server.requested()).isEqualTo("/kinds");
        }
    }

    @Test
    void returnsTheReasonOfTheApi() throws Exception {
        try (TestServer server = new TestServer(404, "{\"error\":\"We don't have \\u201cnope\\u201d.\"}")) {
            assertThat(server.tool().getSoftwareCost("nope", 5))
                    .isEqualTo("Error: Skip The Rest API request failed: HTTP 404. We don't have \u201cnope\u201d. "
                            + "Call listSoftwareKinds to see what is covered.");
        }
    }

    @Test
    void returnsTheRateLimitAndAServerErrorAsText() throws Exception {
        try (TestServer server = new TestServer(429, "")) {
            assertThat(server.tool().listSoftwareKinds())
                    .isEqualTo("Error: Skip The Rest API request failed: "
                            + "HTTP 429, more than 120 requests in a minute. Retry in a minute.");
        }
        try (TestServer server = new TestServer(502, "<html>Bad gateway</html>")) {
            assertThat(server.tool().listSoftwareKinds())
                    .isEqualTo("Error: Skip The Rest API request failed: HTTP 502.");
        }
    }

    static Stream<Arguments> unexpectedAnswers() {
        return Stream.of(
                Arguments.of("[]", "the answer is not a JSON object."),
                Arguments.of("", "the answer is not a JSON object."),
                Arguments.of("<html></html>", "the answer is not valid JSON."),
                Arguments.of("{}", "the answer has an unexpected shape, \"kinds\" is missing."),
                Arguments.of("{\"kinds\":{}}", "the answer has an unexpected shape, \"kinds\" is missing."),
                Arguments.of(
                        "{\"kinds\":[{\"tools\":3}]}", "the answer has an unexpected shape, \"name\" is missing."));
    }

    @ParameterizedTest
    @MethodSource("unexpectedAnswers")
    void saysSoWhenTheAnswerHasAnotherShape(String body, String reason) throws Exception {
        try (TestServer server = new TestServer(200, body)) {
            assertThat(server.tool().listSoftwareKinds())
                    .isEqualTo("Error: Skip The Rest API request failed: " + reason);
        }
    }

    @Test
    void anEmptyListIsNoError() throws Exception {
        try (TestServer server = new TestServer(200, "{\"kinds\":[]}")) {
            assertThat(server.tool().listSoftwareKinds()).isEqualTo("No kinds of software found.");
        }
    }

    @Test
    void refusesWrongArgumentsWithoutARequest() throws Exception {
        try (TestServer server = new TestServer(200, "{}")) {
            SkipTheRestTool tool = server.tool();

            assertThat(tool.getSoftwareCost(" ", 5)).startsWith("Error: tool ");
            assertThat(tool.getSoftwareCost("Planner", null)).startsWith("Error: people ");
            assertThat(tool.getSoftwareCost("Planner", 0)).isEqualTo("Error: people must be 1 or more.");
            assertThat(tool.findSoftware(null, 5)).startsWith("Error: need ");
            assertThat(tool.compareSoftware(null, 5)).startsWith("Error: tools ");
            assertThat(tool.compareSoftware(List.of("A"), 5)).isEqualTo("Error: tools must hold two to four names.");
            assertThat(server.requested()).isNull();
        }
    }

    @Test
    void tellsATimeoutFromARefusedConnection() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        try (TestServer server = new TestServer(200, "{}", closed)) {
            SkipTheRestTool slow = SkipTheRestTool.builder()
                    .baseUrl(server.baseUrl())
                    .timeout(Duration.ofMillis(200))
                    .build();
            assertThat(slow.listSoftwareKinds())
                    .isEqualTo("Error: Skip The Rest API request failed: no answer within 200 ms.");
            closed.countDown();
        }

        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        SkipTheRestTool refused = SkipTheRestTool.builder()
                .baseUrl("http://localhost:" + freePort)
                .build();
        assertThat(refused.listSoftwareKinds())
                .isEqualTo("Error: Skip The Rest API request failed: the connection was refused.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "skiptherest.com/api", "ftp://skiptherest.com/api"})
    void refusesABaseUrlThatIsNoWebAddress(String baseUrl) {
        SkipTheRestTool.Builder builder = SkipTheRestTool.builder().baseUrl(baseUrl);

        assertThatThrownBy(builder::build)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("baseUrl");
    }

    private static final class TestServer implements AutoCloseable {

        private final HttpServer server;
        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private final AtomicReference<String> requested = new AtomicReference<>();

        private TestServer(int statusCode, String body) throws IOException {
            this(statusCode, body, new CountDownLatch(0));
        }

        private TestServer(int statusCode, String body, CountDownLatch answerAfter) throws IOException {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(executor);
            server.createContext("/", exchange -> {
                requested.set(exchange.getRequestURI().toString());
                try {
                    answerAfter.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(statusCode, bytes.length == 0 ? -1 : bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
        }

        private String baseUrl() {
            return "http://localhost:" + server.getAddress().getPort();
        }

        private SkipTheRestTool tool() {
            return SkipTheRestTool.builder()
                    .baseUrl(baseUrl() + "/")
                    .timeout(Duration.ofSeconds(5))
                    .build();
        }

        private String requested() {
            return requested.get();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
