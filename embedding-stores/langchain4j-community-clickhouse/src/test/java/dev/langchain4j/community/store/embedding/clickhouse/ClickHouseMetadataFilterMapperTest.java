package dev.langchain4j.community.store.embedding.clickhouse;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.clickhouse.data.ClickHouseDataType;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClickHouseMetadataFilterMapperTest {

    private final ClickHouseMetadataFilterMapper mapper = new ClickHouseMetadataFilterMapper(
            Map.of("id", "id", "text", "text", "embedding", "embedding"),
            Map.of(
                    "name", ClickHouseDataType.String,
                    "uuid", ClickHouseDataType.UUID,
                    "count", ClickHouseDataType.Int32,
                    "price", ClickHouseDataType.Float64,
                    "active", ClickHouseDataType.Bool));

    @Test
    void should_bind_special_characters_raw_and_leave_escaping_to_the_client() {

        // client-v2 (>=0.11) escapes backslash, tab and newline in String parameters itself;
        // pre-escaping here would double-escape and corrupt the values
        WhereClause whereClause = mapper.map(metadataKey("name").isEqualTo("a\\b\tc\nd\re"));

        assertThat(whereClause.parameters()).containsExactly(entry("p0", "a\\b\tc\nd\re"));
    }

    @Test
    void should_bind_values_of_not_in_as_parameters() {

        WhereClause whereClause = mapper.map(metadataKey("name").isNotIn(List.of("a'", "b")));

        assertThat(whereClause.sql()).isEqualTo("((`name` NOT IN ({p0:String},{p1:String})) OR (`name` IS NULL))");
        assertThat(whereClause.parameters()).containsOnlyKeys("p0", "p1");
        assertThat(whereClause.parameters().values()).containsExactlyInAnyOrder("a'", "b");
    }

    @Test
    void should_bind_uuid_value_as_string_parameter() {

        UUID uuid = UUID.randomUUID();

        WhereClause whereClause = mapper.map(metadataKey("uuid").isEqualTo(uuid));

        assertThat(whereClause.sql()).isEqualTo("(`uuid` == {p0:String})");
        assertThat(whereClause.parameters()).containsExactly(entry("p0", uuid.toString()));
    }

    @Test
    void should_bind_number_and_boolean_values_with_their_own_types() {

        WhereClause whereClause = mapper.map(metadataKey("count")
                .isGreaterThan(1)
                .and(metadataKey("count").isLessThan(10L))
                .and(metadataKey("price").isLessThanOrEqualTo(2.5))
                .and(new IsEqualTo("active", true)));

        assertThat(whereClause.sql())
                .isEqualTo("((((`count` > {p0:Int64}) AND (`count` < {p1:Int64})) AND (`price` <= {p2:Float64}))"
                        + " AND (`active` == {p3:Bool}))");
        assertThat(whereClause.parameters())
                .containsExactly(entry("p0", "1"), entry("p1", "10"), entry("p2", "2.5"), entry("p3", "true"));
    }

    @Test
    void should_bind_number_compared_with_string_column_as_string_parameter() {

        WhereClause whereClause = mapper.map(metadataKey("name").isEqualTo(1.5f));

        assertThat(whereClause.sql()).isEqualTo("(`name` == {p0:String})");
        assertThat(whereClause.parameters()).containsExactly(entry("p0", "1.5"));
    }

    @Test
    void should_match_contains_value_literally() {

        WhereClause whereClause = mapper.map(metadataKey("name").containsString("50%_off'"));

        assertThat(whereClause.sql()).isEqualTo("(position(`name`, {p0:String}) > 0)");
        assertThat(whereClause.parameters()).containsExactly(entry("p0", "50%_off'"));
    }

    @Test
    void should_number_parameters_across_nested_filters() {

        Filter filter = Filter.not(
                metadataKey("name").isEqualTo("a").or(metadataKey("name").isNotEqualTo("b")));

        WhereClause whereClause = mapper.map(filter);

        String expression = "((`name` == {p0:String}) OR ((`name` <> {p1:String}) OR (`name` IS NULL)))";
        assertThat(whereClause.sql()).isEqualTo("((NOT " + expression + ") OR (" + expression + " IS NULL))");
        assertThat(whereClause.parameters()).containsExactly(entry("p0", "a"), entry("p1", "b"));
    }
}
