package dev.langchain4j.community.prompt.optimizer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.Experimental;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * Built-in {@link Metric}s.
 */
@Experimental
public final class Metrics {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Metrics() {}

    /**
     * 1.0 when the output equals the expected output, else 0.0. Strings are compared after trimming.
     */
    public static <I, O> Metric<I, O> exactMatch() {
        return (example, output) -> {
            Object expected = example.expected();
            if (expected instanceof String e && output instanceof String o) {
                return e.trim().equals(o.trim()) ? 1.0 : 0.0;
            }
            return Objects.equals(expected, output) ? 1.0 : 0.0;
        };
    }

    /**
     * Compares JSON objects field by field. The score is the share of fields whose values match.
     * With no field names, every field of the expected object is compared. Output that is not a JSON
     * object scores 0.0. A JSON object wrapped in a Markdown code fence is accepted.
     *
     * @param fields the top-level fields to compare
     */
    public static <I> Metric<I, String> jsonFields(String... fields) {
        List<String> names = List.of(fields);
        return (example, output) -> {
            JsonNode expected = parseObject(example.expected());
            if (expected == null) {
                throw new IllegalArgumentException("expected output is not a JSON object: " + example.expected());
            }
            JsonNode actual = parseObject(output);
            if (actual == null) {
                return 0.0;
            }
            List<String> compared = names.isEmpty() ? fieldNames(expected) : names;
            if (compared.isEmpty()) {
                return actual.isEmpty() ? 1.0 : 0.0;
            }
            int matching = 0;
            for (String name : compared) {
                if (Objects.equals(expected.get(name), actual.get(name))) {
                    matching++;
                }
            }
            return (double) matching / compared.size();
        };
    }

    static JsonNode parseObject(String text) {
        if (text == null) {
            return null;
        }
        String json = text.trim();
        if (json.startsWith("```")) {
            int firstLineEnd = json.indexOf('\n');
            int fenceEnd = json.lastIndexOf("```");
            if (firstLineEnd < 0 || fenceEnd <= firstLineEnd) {
                return null;
            }
            json = json.substring(firstLineEnd + 1, fenceEnd).trim();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            names.add(it.next());
        }
        return names;
    }
}
