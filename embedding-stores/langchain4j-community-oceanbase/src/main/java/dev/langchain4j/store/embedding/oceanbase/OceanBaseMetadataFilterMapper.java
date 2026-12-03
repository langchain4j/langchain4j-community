package dev.langchain4j.store.embedding.oceanbase;

import static java.lang.String.format;

import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.ContainsString;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsGreaterThan;
import dev.langchain4j.store.embedding.filter.comparison.IsGreaterThanOrEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsIn;
import dev.langchain4j.store.embedding.filter.comparison.IsLessThan;
import dev.langchain4j.store.embedding.filter.comparison.IsLessThanOrEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsNotEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsNotIn;
import dev.langchain4j.store.embedding.filter.logical.And;
import dev.langchain4j.store.embedding.filter.logical.Not;
import dev.langchain4j.store.embedding.filter.logical.Or;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

class OceanBaseMetadataFilterMapper {

    private OceanBaseMetadataFilterMapper() throws InstantiationException {
        throw new InstantiationException("Cannot instantiate utility class");
    }

    /**
     * Maps a Filter to SQL WHERE clause expression.
     * Supports filtering by table columns (id, text, metadata, vector) and metadata fields.
     *
     * @param filter          The filter to convert
     * @param fieldDefinition Field definition containing table column names
     * @return SQL WHERE clause expression with {@code ?} placeholders, and the values to bind to them
     */
    static WhereClause map(Filter filter, FieldDefinition fieldDefinition) {
        List<Object> parameters = new ArrayList<>();
        String sql = map(filter, fieldDefinition, parameters);
        return new WhereClause(sql, parameters);
    }

    private static String map(Filter filter, FieldDefinition fieldDefinition, List<Object> parameters) {
        if (filter instanceof ContainsString containsString) {
            return mapContains(containsString, fieldDefinition, parameters);
        } else if (filter instanceof IsEqualTo isEqualTo) {
            return mapEqual(isEqualTo, fieldDefinition, parameters);
        } else if (filter instanceof IsNotEqualTo isNotEqualTo) {
            return mapNotEqual(isNotEqualTo, fieldDefinition, parameters);
        } else if (filter instanceof IsGreaterThan isGreaterThan) {
            return mapGreaterThan(isGreaterThan, fieldDefinition, parameters);
        } else if (filter instanceof IsGreaterThanOrEqualTo isGreaterThanOrEqualTo) {
            return mapGreaterThanOrEqual(isGreaterThanOrEqualTo, fieldDefinition, parameters);
        } else if (filter instanceof IsLessThan isLessThan) {
            return mapLessThan(isLessThan, fieldDefinition, parameters);
        } else if (filter instanceof IsLessThanOrEqualTo isLessThanOrEqualTo) {
            return mapLessThanOrEqual(isLessThanOrEqualTo, fieldDefinition, parameters);
        } else if (filter instanceof IsIn isIn) {
            return mapIn(isIn, fieldDefinition, parameters);
        } else if (filter instanceof IsNotIn isNotIn) {
            return mapNotIn(isNotIn, fieldDefinition, parameters);
        } else if (filter instanceof And and) {
            return mapAnd(and, fieldDefinition, parameters);
        } else if (filter instanceof Not not) {
            return mapNot(not, fieldDefinition, parameters);
        } else if (filter instanceof Or or) {
            return mapOr(or, fieldDefinition, parameters);
        } else {
            throw new UnsupportedOperationException(
                    "Unsupported filter type: " + filter.getClass().getName());
        }
    }

    /**
     * Converts a filter key to SQL expression.
     * If the key matches a table column name, returns the column name directly.
     * Otherwise, returns JSON_EXTRACT expression for metadata field access.
     *
     * @param key             The filter key
     * @param fieldDefinition Field definition containing table column names
     * @return SQL expression for the key
     */
    private static String convertKey(String key, FieldDefinition fieldDefinition) {
        String keyLower = key.toLowerCase();
        // Check if key matches table column names (case-insensitive)
        if (keyLower.equals(fieldDefinition.getIdFieldName().toLowerCase())) {
            return fieldDefinition.getIdFieldName();
        } else if (keyLower.equals(fieldDefinition.getTextFieldName().toLowerCase())
                || keyLower.equals("document")
                || keyLower.equals("text")) {
            return fieldDefinition.getTextFieldName();
        } else if (keyLower.equals(fieldDefinition.getMetadataFieldName().toLowerCase())
                || keyLower.equals("metadata")) {
            return fieldDefinition.getMetadataFieldName();
        } else if (keyLower.equals(fieldDefinition.getVectorFieldName().toLowerCase())
                || keyLower.equals("vector")
                || keyLower.equals("embedding")) {
            return fieldDefinition.getVectorFieldName();
        } else {
            // Metadata field - use JSON_EXTRACT
            // Return the expression that will be used for comparison
            return format("JSON_UNQUOTE(JSON_EXTRACT(%s, %s))", fieldDefinition.getMetadataFieldName(), jsonPath(key));
        }
    }

    private static String mapContains(
            ContainsString containsString, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(containsString.key(), fieldDefinition);
        return format(
                "%s LIKE %s ESCAPE '!'",
                keyExpr, formatValue(likePattern(containsString.comparisonValue()), parameters));
    }

    private static String mapEqual(IsEqualTo isEqualTo, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isEqualTo.key(), fieldDefinition);
        return format("%s = %s", keyExpr, formatValue(isEqualTo.comparisonValue(), parameters));
    }

    private static String mapNotEqual(
            IsNotEqualTo isNotEqualTo, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isNotEqualTo.key(), fieldDefinition);
        // For metadata fields, NOT EQUAL should also include NULL values
        // (when the field doesn't exist in metadata)
        if (keyExpr.contains("JSON_EXTRACT")) {
            String jsonExtractExpr = extractJsonExtractExpression(keyExpr);
            // NOT EQUAL should match: (field != value OR JSON_EXTRACT IS NULL)
            return format(
                    "(%s != %s OR %s IS NULL)",
                    keyExpr, formatValue(isNotEqualTo.comparisonValue(), parameters), jsonExtractExpr);
        }
        // For non-metadata fields, use standard NOT EQUAL
        return format("%s != %s", keyExpr, formatValue(isNotEqualTo.comparisonValue(), parameters));
    }

    private static String mapGreaterThan(
            IsGreaterThan isGreaterThan, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isGreaterThan.key(), fieldDefinition);
        return format("%s > %s", keyExpr, formatValue(isGreaterThan.comparisonValue(), parameters));
    }

    private static String mapGreaterThanOrEqual(
            IsGreaterThanOrEqualTo isGreaterThanOrEqualTo, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isGreaterThanOrEqualTo.key(), fieldDefinition);
        return format("%s >= %s", keyExpr, formatValue(isGreaterThanOrEqualTo.comparisonValue(), parameters));
    }

    private static String mapLessThan(IsLessThan isLessThan, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isLessThan.key(), fieldDefinition);
        return format("%s < %s", keyExpr, formatValue(isLessThan.comparisonValue(), parameters));
    }

    private static String mapLessThanOrEqual(
            IsLessThanOrEqualTo isLessThanOrEqualTo, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isLessThanOrEqualTo.key(), fieldDefinition);
        return format("%s <= %s", keyExpr, formatValue(isLessThanOrEqualTo.comparisonValue(), parameters));
    }

    private static String mapIn(IsIn isIn, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isIn.key(), fieldDefinition);
        Collection<?> valuesCollection = isIn.comparisonValues();
        List<?> values =
                valuesCollection instanceof List ? (List<?>) valuesCollection : new ArrayList<>(valuesCollection);
        if (values.isEmpty()) {
            return "1=0"; // Always false
        }
        // Convert IN to multiple OR conditions (same approach as reference project)
        // This works reliably for both table columns and JSON_EXTRACT results
        List<String> conditions = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            conditions.add(format("%s = %s", keyExpr, formatValue(values.get(i), parameters)));
        }
        return "(" + String.join(" OR ", conditions) + ")";
    }

    private static String mapNotIn(IsNotIn isNotIn, FieldDefinition fieldDefinition, List<Object> parameters) {
        String keyExpr = convertKey(isNotIn.key(), fieldDefinition);
        Collection<?> valuesCollection = isNotIn.comparisonValues();
        List<?> values =
                valuesCollection instanceof List ? (List<?>) valuesCollection : new ArrayList<>(valuesCollection);
        if (values.isEmpty()) {
            return "1=1"; // Always true
        }
        // For metadata fields, NOT IN should also include NULL values
        if (keyExpr.contains("JSON_EXTRACT")) {
            String jsonExtractExpr = extractJsonExtractExpression(keyExpr);
            // Convert NOT IN to NOT (OR conditions) with NULL check
            List<String> conditions = new ArrayList<>();
            for (int i = 0; i < values.size(); i++) {
                conditions.add(format("%s = %s", keyExpr, formatValue(values.get(i), parameters)));
            }
            return format("(NOT (%s) OR %s IS NULL)", String.join(" OR ", conditions), jsonExtractExpr);
        }
        // For non-metadata fields, use standard NOT IN
        List<String> conditions = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            conditions.add(format("%s = %s", keyExpr, formatValue(values.get(i), parameters)));
        }
        return "NOT (" + String.join(" OR ", conditions) + ")";
    }

    private static String mapAnd(And and, FieldDefinition fieldDefinition, List<Object> parameters) {
        return format(
                "(%s AND %s)",
                map(and.left(), fieldDefinition, parameters), map(and.right(), fieldDefinition, parameters));
    }

    private static String mapNot(Not not, FieldDefinition fieldDefinition, List<Object> parameters) {
        Filter innerFilter = not.expression();

        // For metadata fields, NOT should also include NULL values
        // (when the field doesn't exist in metadata)
        // Extract the key expression if it's a comparison filter
        String keyExpr = extractKeyExpression(innerFilter, fieldDefinition);
        if (keyExpr != null && keyExpr.contains("JSON_EXTRACT")) {
            // Extract the JSON_EXTRACT expression itself (before JSON_UNQUOTE)
            // This is needed to check if the field exists in JSON
            String jsonExtractExpr = extractJsonExtractExpression(keyExpr);

            // For metadata fields, we need to handle NULL values explicitly
            // Convert NOT filter to equivalent form that includes NULL check
            if (innerFilter instanceof IsEqualTo isEqualTo) {
                // NOT (field = value) should be: (field != value OR JSON_EXTRACT IS NULL)
                // When field doesn't exist, JSON_EXTRACT returns NULL
                return format(
                        "(%s != %s OR %s IS NULL)",
                        keyExpr, formatValue(isEqualTo.comparisonValue(), parameters), jsonExtractExpr);
            } else if (innerFilter instanceof ContainsString containsString) {
                // NOT (field LIKE '%value%') should be: (field NOT LIKE '%value%' OR JSON_EXTRACT IS NULL)
                return format(
                        "(%s NOT LIKE %s ESCAPE '!' OR %s IS NULL)",
                        keyExpr,
                        formatValue(likePattern(containsString.comparisonValue()), parameters),
                        jsonExtractExpr);
            } else if (innerFilter instanceof IsIn isIn) {
                // NOT (field IN (v1, v2, ...)) should be: (field NOT IN (v1, v2, ...) OR JSON_EXTRACT IS NULL)
                Collection<?> valuesCollection = isIn.comparisonValues();
                List<?> values = valuesCollection instanceof List
                        ? (List<?>) valuesCollection
                        : new ArrayList<>(valuesCollection);
                if (values.isEmpty()) {
                    return format("(%s IS NOT NULL)", jsonExtractExpr); // NOT IN empty set means field exists
                }
                List<String> valueStrings = new ArrayList<>();
                for (Object value : values) {
                    valueStrings.add(formatValue(value, parameters));
                }
                return format(
                        "(%s NOT IN (%s) OR %s IS NULL)", keyExpr, String.join(", ", valueStrings), jsonExtractExpr);
            } else {
                // For other comparison filters, use NOT with NULL check
                String innerExpr = map(innerFilter, fieldDefinition, parameters);
                return format("(NOT (%s) OR %s IS NULL)", innerExpr, jsonExtractExpr);
            }
        }

        // For non-metadata fields, use standard NOT
        String innerExpr = map(innerFilter, fieldDefinition, parameters);
        return format("NOT (%s)", innerExpr);
    }

    /**
     * Extracts the JSON_EXTRACT expression from a JSON_UNQUOTE(JSON_EXTRACT(...)) expression.
     * For example: "JSON_UNQUOTE(JSON_EXTRACT(metadata_field, '$.name'))" -> "JSON_EXTRACT(metadata_field, '$.name')"
     */
    private static String extractJsonExtractExpression(String keyExpr) {
        // If keyExpr is JSON_UNQUOTE(JSON_EXTRACT(...)), extract the JSON_EXTRACT part
        if (keyExpr.startsWith("JSON_UNQUOTE(") && keyExpr.endsWith(")")) {
            String inner = keyExpr.substring("JSON_UNQUOTE(".length(), keyExpr.length() - 1);
            if (inner.startsWith("JSON_EXTRACT(")) {
                return inner;
            }
        }
        // If it's already JSON_EXTRACT, return as is
        if (keyExpr.startsWith("JSON_EXTRACT(")) {
            return keyExpr;
        }
        // Fallback: return the original expression
        return keyExpr;
    }

    /**
     * Extracts the key expression from a filter if it's a comparison filter.
     * Returns null if the filter doesn't have a single key.
     */
    private static String extractKeyExpression(Filter filter, FieldDefinition fieldDefinition) {
        if (filter instanceof ContainsString containsString) {
            return convertKey(containsString.key(), fieldDefinition);
        } else if (filter instanceof IsEqualTo isEqualTo) {
            return convertKey(isEqualTo.key(), fieldDefinition);
        } else if (filter instanceof IsNotEqualTo isNotEqualTo) {
            return convertKey(isNotEqualTo.key(), fieldDefinition);
        } else if (filter instanceof IsGreaterThan isGreaterThan) {
            return convertKey(isGreaterThan.key(), fieldDefinition);
        } else if (filter instanceof IsGreaterThanOrEqualTo isGreaterThanOrEqualTo) {
            return convertKey(isGreaterThanOrEqualTo.key(), fieldDefinition);
        } else if (filter instanceof IsLessThan isLessThan) {
            return convertKey(isLessThan.key(), fieldDefinition);
        } else if (filter instanceof IsLessThanOrEqualTo isLessThanOrEqualTo) {
            return convertKey(isLessThanOrEqualTo.key(), fieldDefinition);
        } else if (filter instanceof IsIn isIn) {
            return convertKey(isIn.key(), fieldDefinition);
        } else if (filter instanceof IsNotIn isNotIn) {
            return convertKey(isNotIn.key(), fieldDefinition);
        }
        // For complex filters (And, Or, Not), we can't extract a single key
        return null;
    }

    private static String mapOr(Or or, FieldDefinition fieldDefinition, List<Object> parameters) {
        return format(
                "(%s OR %s)",
                map(or.left(), fieldDefinition, parameters), map(or.right(), fieldDefinition, parameters));
    }

    private static String formatValue(Object value, List<Object> parameters) {
        parameters.add(value instanceof Number || value instanceof Boolean ? value : String.valueOf(value));
        return "?";
    }

    private static String likePattern(String value) {
        return "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static String jsonPath(String key) {
        // the key is a quoted member of the JSON path, so it is always read as one name
        String path = "$.\"" + key.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        return "'" + path.replace("\\", "\\\\").replace("'", "''") + "'";
    }
}
