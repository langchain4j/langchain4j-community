package dev.langchain4j.community.store.embedding.cloudsql.filter;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PostgresFilterMapperTest {

    private final PostgresFilterMapper mapper = new PostgresFilterMapper();

    @Test
    void should_escape_every_value_of_in_and_not_in() {
        assertThat(mapper.map(metadataKey("name").isNotIn("O'Brien")))
                .isEqualTo("(\"name\" IS NULL OR \"name\" NOT IN (E'O''Brien'))");
    }

    @Test
    void should_quote_uuid_values() {
        UUID uuid = UUID.randomUUID();

        assertThat(mapper.map(metadataKey("id").isEqualTo(uuid)))
                .isEqualTo("(\"id\" IS NOT NULL AND \"id\" = E'" + uuid + "')");
    }

    @Test
    void should_keep_numbers_and_booleans_as_they_are() {
        assertThat(mapper.map(metadataKey("age").isGreaterThan(20))).isEqualTo("\"age\" > 20");
        assertThat(mapper.map(metadataKey("price").isLessThanOrEqualTo(1.5))).isEqualTo("\"price\" <= 1.5");
        assertThat(mapper.map(new IsEqualTo("active", true)))
                .isEqualTo("(\"active\" IS NOT NULL AND \"active\" = true)");
    }

    @Test
    void should_match_contains_value_literally() {
        assertThat(mapper.map(metadataKey("name").containsString("50%_off\\'")))
                .isEqualTo("\"name\" ILIKE E'%50\\\\%\\\\_off\\\\\\\\''%'");
    }

    @Test
    void should_parenthesise_compound_conditions() {
        assertThat(mapper.map(metadataKey("tenant")
                        .isEqualTo("a")
                        .and(metadataKey("k").isNotEqualTo("x"))))
                .isEqualTo(
                        "((\"tenant\" IS NOT NULL AND \"tenant\" = E'a')" + " AND (\"k\" IS NULL OR \"k\" != E'x'))");
        assertThat(mapper.map(metadataKey("tenant")
                        .isEqualTo("a")
                        .and(metadataKey("k").isNotIn("x"))))
                .isEqualTo("((\"tenant\" IS NOT NULL AND \"tenant\" = E'a')"
                        + " AND (\"k\" IS NULL OR \"k\" NOT IN (E'x')))");
        assertThat(mapper.map(Filter.not(metadataKey("k").isGreaterThan(1))
                        .or(metadataKey("k").isLessThan(0))))
                .isEqualTo("((NOT(\"k\" > 1)) OR \"k\" < 0)");
    }
}
