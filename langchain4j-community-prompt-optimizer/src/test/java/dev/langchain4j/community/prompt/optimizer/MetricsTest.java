package dev.langchain4j.community.prompt.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MetricsTest {

    @Test
    void exactMatchTrimsStrings() {
        Metric<String, String> m = Metrics.exactMatch();
        assertEquals(1.0, m.score(Example.of("q", "Paris"), "  Paris\n"));
        assertEquals(0.0, m.score(Example.of("q", "Paris"), "paris"));
    }

    @Test
    void exactMatchComparesOtherTypesWithEquals() {
        Metric<String, Integer> m = Metrics.exactMatch();
        assertEquals(1.0, m.score(Example.of("q", 42), 42));
        assertEquals(0.0, m.score(Example.of("q", 42), 41));
        assertEquals(0.0, m.score(Example.of("q", 42), null));
        Metric<String, Object> mixed = Metrics.exactMatch();
        assertEquals(0.0, mixed.score(Example.of("q", "42"), 42));
    }

    @Test
    void jsonFieldsComparesAllExpectedFieldsByDefault() {
        Metric<String, String> m = Metrics.jsonFields();
        Example<String, String> e = Example.of("q", "{\"name\":\"Asha\",\"city\":\"Pune\"}");
        assertEquals(1.0, m.score(e, "{\"city\":\"Pune\",\"name\":\"Asha\",\"extra\":1}"));
        assertEquals(0.5, m.score(e, "{\"name\":\"Asha\",\"city\":\"Lyon\"}"));
        assertEquals(0.0, m.score(e, "{}"));
    }

    @Test
    void jsonFieldsComparesOnlyTheNamedFields() {
        Metric<String, String> m = Metrics.jsonFields("name");
        Example<String, String> e = Example.of("q", "{\"name\":\"Asha\",\"city\":\"Pune\"}");
        assertEquals(1.0, m.score(e, "{\"name\":\"Asha\",\"city\":\"Lyon\"}"));
        assertEquals(0.0, m.score(e, "{\"city\":\"Pune\"}"));
    }

    @Test
    void jsonFieldsComparesValuesWithTheirTypes() {
        Metric<String, String> m = Metrics.jsonFields();
        Example<String, String> e = Example.of("q", "{\"count\":3,\"tags\":[\"a\",\"b\"]}");
        assertEquals(1.0, m.score(e, "{\"count\":3,\"tags\":[\"a\",\"b\"]}"));
        assertEquals(0.0, m.score(e, "{\"count\":\"3\",\"tags\":[\"b\",\"a\"]}"));
    }

    @Test
    void jsonFieldsAcceptsAFencedObject() {
        Metric<String, String> m = Metrics.jsonFields();
        Example<String, String> e = Example.of("q", "{\"a\":1}");
        assertEquals(1.0, m.score(e, "```json\n{\"a\":1}\n```"));
        assertEquals(1.0, m.score(e, "```\n{\"a\":1}\n```"));
    }

    @Test
    void jsonFieldsScoresNonObjectsZero() {
        Metric<String, String> m = Metrics.jsonFields();
        Example<String, String> e = Example.of("q", "{\"a\":1}");
        assertEquals(0.0, m.score(e, "not json"));
        assertEquals(0.0, m.score(e, "[1,2]"));
        assertEquals(0.0, m.score(e, null));
        assertEquals(0.0, m.score(e, "```json {\"a\":1}```"));
        assertEquals(0.0, m.score(e, ""));
    }

    @Test
    void jsonFieldsWithAnEmptyExpectedObject() {
        Metric<String, String> m = Metrics.jsonFields();
        Example<String, String> e = Example.of("q", "{}");
        assertEquals(1.0, m.score(e, "{}"));
        assertEquals(0.0, m.score(e, "{\"a\":1}"));
    }

    @Test
    void jsonFieldsRejectsAnExpectedOutputThatIsNotAnObject() {
        Metric<String, String> m = Metrics.jsonFields();
        assertThrows(IllegalArgumentException.class, () -> m.score(Example.of("q", "plain text"), "{}"));
    }

    @Test
    void parseObjectHandlesEdgeCases() {
        assertNull(Metrics.parseObject(null));
        assertNull(Metrics.parseObject("```"));
        assertNull(Metrics.parseObject("42"));
    }

    @Test
    void examplesRejectNulls() {
        assertThrows(IllegalArgumentException.class, () -> Example.of(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> Example.of("x", null));
        assertThrows(IllegalArgumentException.class, () -> new Demo(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> new Demo("x", null));
    }
}
