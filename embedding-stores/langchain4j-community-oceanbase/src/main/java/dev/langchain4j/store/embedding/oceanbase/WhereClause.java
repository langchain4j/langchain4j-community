package dev.langchain4j.store.embedding.oceanbase;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

/**
 * A SQL condition with {@code ?} placeholders and the values to bind to them, in order.
 */
record WhereClause(String sql, List<Object> parameters) {

    /**
     * @return the index after the last bound parameter
     */
    int bindParameters(PreparedStatement statement, int firstIndex) throws SQLException {
        int index = firstIndex;
        for (Object parameter : parameters) {
            if (parameter instanceof Number || parameter instanceof Boolean) {
                statement.setObject(index++, parameter);
            } else {
                statement.setString(index++, String.valueOf(parameter));
            }
        }
        return index;
    }
}
