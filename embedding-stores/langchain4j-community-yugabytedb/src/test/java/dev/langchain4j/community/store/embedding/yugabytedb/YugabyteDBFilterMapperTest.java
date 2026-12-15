package dev.langchain4j.community.store.embedding.yugabytedb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.store.embedding.filter.Filter;
import org.junit.jupiter.api.Test;

class YugabyteDBFilterMapperTest {

    private final JsonFilterMapper jsonMapper = new JsonFilterMapper("metadata");
    private final ColumnFilterMapper columnMapper = new ColumnFilterMapper();

    @Test
    void should_bind_numbers_as_parameters() {

        WhereClause whereClause = jsonMapper.map(
                metadataKey("age").isGreaterThan(20).and(metadataKey("price").isLessThanOrEqualTo(1.5)));

        assertThat(whereClause.sql()).isEqualTo("((metadata->>'age')::int > ? and (metadata->>'price')::float8 <= ?)");
        assertThat(whereClause.parameters()).containsExactly("20", "1.5");
    }

    @Test
    void should_match_contains_value_literally() {

        WhereClause whereClause = jsonMapper.map(metadataKey("name").containsString("a.*"));

        assertThat(whereClause.sql())
                .isEqualTo("((metadata->>'name')::text is not null"
                        + " and position(? in (metadata->>'name')::text) > 0)");
        assertThat(whereClause.parameters()).containsExactly("a.*");
    }

    @Test
    void should_fail_when_column_key_is_not_a_plain_identifier() {

        assertThatThrownBy(() -> columnMapper.map(metadataKey("1name").isIn("a")))
                .isExactlyInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_parenthesise_compound_conditions() {

        WhereClause notEqual = jsonMapper.map(
                metadataKey("tenant").isEqualTo("a").and(metadataKey("k").isNotEqualTo("x")));
        WhereClause notIn = columnMapper.map(
                metadataKey("tenant").isEqualTo("a").and(metadataKey("k").isNotIn("x")));
        WhereClause not = columnMapper.map(Filter.not(metadataKey("k").isGreaterThan(1))
                .or(metadataKey("k").isLessThan(0)));

        assertThat(notEqual.sql())
                .isEqualTo("(((metadata->>'tenant')::text is not null and (metadata->>'tenant')::text = ?)"
                        + " and ((metadata->>'k')::text is null or (metadata->>'k')::text != ?))");
        assertThat(notIn.sql())
                .isEqualTo("((tenant::text is not null and tenant::text = ?) and (k is null or k not in (?)))");
        assertThat(not.sql()).isEqualTo("((not(k::int > ?)) or k::int < ?)");
    }
}
