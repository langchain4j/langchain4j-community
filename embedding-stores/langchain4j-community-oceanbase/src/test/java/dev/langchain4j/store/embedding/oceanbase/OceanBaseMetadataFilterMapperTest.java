package dev.langchain4j.store.embedding.oceanbase;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.store.embedding.filter.Filter;
import org.junit.jupiter.api.Test;

class OceanBaseMetadataFilterMapperTest {

    private static final FieldDefinition FIELDS = new FieldDefinition("id", "text", "metadata", "vector");

    @Test
    void should_bind_numbers_as_numbers() {

        WhereClause whereClause = OceanBaseMetadataFilterMapper.map(
                metadataKey("age").isGreaterThan(18).and(metadataKey("price").isLessThanOrEqualTo(1.5)), FIELDS);

        assertThat(whereClause.sql())
                .isEqualTo("(JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"age\"')) > ?"
                        + " AND JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"price\"')) <= ?)");
        assertThat(whereClause.parameters()).containsExactly(18, 1.5);
    }

    @Test
    void should_keep_null_check_and_parameter_order_for_not_equal() {

        WhereClause whereClause = OceanBaseMetadataFilterMapper.map(
                metadataKey("tenant")
                        .isEqualTo("a")
                        .and(Filter.not(metadataKey("k").isIn("x"))),
                FIELDS);

        assertThat(whereClause.sql())
                .isEqualTo("(JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"tenant\"')) = ?"
                        + " AND (JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"k\"')) NOT IN (?)"
                        + " OR JSON_EXTRACT(metadata, '$.\"k\"') IS NULL))");
        assertThat(whereClause.parameters()).containsExactly("a", "x");
    }

    @Test
    void should_match_contains_value_literally() {

        WhereClause whereClause =
                OceanBaseMetadataFilterMapper.map(metadataKey("k").containsString("50%_off!"), FIELDS);

        assertThat(whereClause.sql()).isEqualTo("JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"k\"')) LIKE ? ESCAPE '!'");
        assertThat(whereClause.parameters()).containsExactly("%50!%!_off!!%");
    }

    @Test
    void should_quote_key_as_one_json_path_member() {

        WhereClause special =
                OceanBaseMetadataFilterMapper.map(metadataKey("a\"b\\c.d$*").isEqualTo("v"), FIELDS);

        assertThat(special.sql()).isEqualTo("JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.\"a\\\\\"b\\\\\\\\c.d$*\"')) = ?");
    }
}
