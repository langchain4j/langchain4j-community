package dev.langchain4j.community.store.embedding.clickhouse;

import java.util.Map;

/**
 * A SQL condition with {@code {name:Type}} query parameter placeholders and the values to send for them.
 */
record WhereClause(String sql, Map<String, Object> parameters) {

    static final WhereClause EMPTY = new WhereClause("", Map.of());
}
