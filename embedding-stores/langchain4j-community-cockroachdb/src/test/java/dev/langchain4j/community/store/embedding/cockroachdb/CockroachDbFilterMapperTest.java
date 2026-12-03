package dev.langchain4j.community.store.embedding.cockroachdb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.store.embedding.filter.Filter;
import org.junit.jupiter.api.Test;

class CockroachDbFilterMapperTest {

    private final CockroachDbFilterMapper mapper = new CockroachDbFilterMapper("metadata");

    @Test
    void should_parenthesise_compound_conditions() {
        assertThat(mapper.map(metadataKey("tenant")
                        .isEqualTo("a")
                        .and(metadataKey("k").isNotEqualTo("x"))))
                .isEqualTo("(((metadata->>'tenant')::text is not null and (metadata->>'tenant')::text = 'a')"
                        + " and ((metadata->>'k')::text is null or (metadata->>'k')::text != 'x'))");
        assertThat(mapper.map(metadataKey("k").isNotEqualTo("x")))
                .isEqualTo("((metadata->>'k')::text is null or (metadata->>'k')::text != 'x')");
        assertThat(mapper.map(Filter.not(metadataKey("k").isGreaterThan(1))
                        .or(metadataKey("k").isLessThan(0))))
                .isEqualTo("((not((metadata->>'k')::int > 1)) or (metadata->>'k')::int < 0)");
    }
}
