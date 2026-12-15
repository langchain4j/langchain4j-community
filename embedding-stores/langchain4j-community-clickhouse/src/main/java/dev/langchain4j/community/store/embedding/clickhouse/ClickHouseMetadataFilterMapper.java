package dev.langchain4j.community.store.embedding.clickhouse;

import static dev.langchain4j.community.store.embedding.clickhouse.ClickHouseMappingKey.ID_MAPPING_KEY;
import static dev.langchain4j.community.store.embedding.clickhouse.ClickHouseMappingKey.TEXT_MAPPING_KEY;

import com.clickhouse.data.ClickHouseDataType;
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
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

class ClickHouseMetadataFilterMapper {

    private final Map<String, String> columnMap;
    private final Map<String, ClickHouseDataType> typeMap;

    ClickHouseMetadataFilterMapper(Map<String, String> columnMap, Map<String, ClickHouseDataType> typeMap) {
        this.columnMap = columnMap;
        this.typeMap = typeMap;
    }

    WhereClause map(Filter filter) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        String sql = map(filter, parameters);
        return new WhereClause(sql, parameters);
    }

    private String map(Filter filter, Map<String, Object> parameters) {
        if (filter instanceof IsEqualTo isEqualTo) {
            return mapEqual(isEqualTo, parameters);
        } else if (filter instanceof IsNotEqualTo isNotEqualTo) {
            return mapNotEqual(isNotEqualTo, parameters);
        } else if (filter instanceof IsGreaterThan isGreaterThan) {
            return mapGreaterThan(isGreaterThan, parameters);
        } else if (filter instanceof IsGreaterThanOrEqualTo isGreaterThanOrEqualTo) {
            return mapGreaterThanOrEqual(isGreaterThanOrEqualTo, parameters);
        } else if (filter instanceof IsLessThan isLessThan) {
            return mapLessThan(isLessThan, parameters);
        } else if (filter instanceof IsLessThanOrEqualTo isLessThanOrEqualTo) {
            return mapLessThanOrEqual(isLessThanOrEqualTo, parameters);
        } else if (filter instanceof IsIn isIn) {
            return mapIn(isIn, parameters);
        } else if (filter instanceof IsNotIn isNotIn) {
            return mapNotIn(isNotIn, parameters);
        } else if (filter instanceof ContainsString containsString) {
            return mapContains(containsString, parameters);
        } else if (filter instanceof And and) {
            return mapAnd(and, parameters);
        } else if (filter instanceof Not not) {
            return mapNot(not, parameters);
        } else if (filter instanceof Or or) {
            return mapOr(or, parameters);
        } else {
            throw new UnsupportedOperationException(
                    "Unsupported filter type: " + filter.getClass().getName());
        }
    }

    private String mapEqual(IsEqualTo isEqualTo, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isEqualTo.key()),
                "==",
                handleSingleValue(isEqualTo.key(), isEqualTo.comparisonValue(), parameters));
    }

    private String mapNotEqual(IsNotEqualTo isNotEqualTo, Map<String, Object> parameters) {
        return mapBinaryOperation(
                mapBinaryOperation(
                        formatKey(isNotEqualTo.key()),
                        "<>",
                        handleSingleValue(isNotEqualTo.key(), isNotEqualTo.comparisonValue(), parameters)),
                "OR",
                mapIsNull(formatKey(isNotEqualTo.key())));
    }

    private String mapGreaterThan(IsGreaterThan isGreaterThan, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isGreaterThan.key()),
                ">",
                handleSingleValue(isGreaterThan.key(), isGreaterThan.comparisonValue(), parameters));
    }

    private String mapGreaterThanOrEqual(
            IsGreaterThanOrEqualTo isGreaterThanOrEqualTo, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isGreaterThanOrEqualTo.key()),
                ">=",
                handleSingleValue(isGreaterThanOrEqualTo.key(), isGreaterThanOrEqualTo.comparisonValue(), parameters));
    }

    private String mapLessThan(IsLessThan isLessThan, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isLessThan.key()),
                "<",
                handleSingleValue(isLessThan.key(), isLessThan.comparisonValue(), parameters));
    }

    private String mapLessThanOrEqual(IsLessThanOrEqualTo isLessThanOrEqualTo, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isLessThanOrEqualTo.key()),
                "<=",
                handleSingleValue(isLessThanOrEqualTo.key(), isLessThanOrEqualTo.comparisonValue(), parameters));
    }

    private String mapIn(IsIn isIn, Map<String, Object> parameters) {
        return mapBinaryOperation(
                formatKey(isIn.key()), "IN", handleMultiValue(isIn.key(), isIn.comparisonValues(), parameters));
    }

    private String mapNotIn(IsNotIn isNotIn, Map<String, Object> parameters) {
        return mapBinaryOperation(
                mapBinaryOperation(
                        formatKey(isNotIn.key()),
                        "NOT IN",
                        handleMultiValue(isNotIn.key(), isNotIn.comparisonValues(), parameters)),
                "OR",
                mapIsNull(formatKey(isNotIn.key())));
    }

    private String mapContains(ContainsString containsString, Map<String, Object> parameters) {
        String position = String.format(
                "position(%s, %s)",
                formatKey(containsString.key()), bindParameter("String", containsString.comparisonValue(), parameters));
        return mapBinaryOperation(position, ">", "0");
    }

    private String mapAnd(And and, Map<String, Object> parameters) {
        return mapBinaryOperation(map(and.left(), parameters), "AND", map(and.right(), parameters));
    }

    private String mapNot(Not not, Map<String, Object> parameters) {
        String expression = map(not.expression(), parameters);
        return mapBinaryOperation(mapUnaryOperation("NOT", expression), "OR", mapIsNull(expression));
    }

    private String mapOr(Or or, Map<String, Object> parameters) {
        return mapBinaryOperation(map(or.left(), parameters), "OR", map(or.right(), parameters));
    }

    private String handleSingleValue(String key, Object value, Map<String, Object> parameters) {
        return bindParameter(parameterType(key, value), value, parameters);
    }

    private String handleMultiValue(String key, Collection<?> values, Map<String, Object> parameters) {
        return "("
                + values.stream()
                        .map(value -> handleSingleValue(key, value, parameters))
                        .collect(Collectors.joining(","))
                + ")";
    }

    private String parameterType(String key, Object value) {
        boolean isIdOrText = key.equals(columnMap.get(ID_MAPPING_KEY)) || key.equals(columnMap.get(TEXT_MAPPING_KEY));
        if (isIdOrText
                || typeMap.get(key) == ClickHouseDataType.UUID
                || typeMap.get(key) == ClickHouseDataType.String) {
            return "String";
        } else if (value instanceof Boolean) {
            return "Bool";
        } else if (value instanceof Float || value instanceof Double || value instanceof BigDecimal) {
            return "Float64";
        } else if (value instanceof BigInteger) {
            return "Int256";
        } else if (value instanceof Number) {
            return "Int64";
        } else {
            return "String";
        }
    }

    private static String bindParameter(String type, Object value, Map<String, Object> parameters) {
        String name = "p" + parameters.size();
        // ClickHouse reads query parameter values in its escaped text format: a backslash starts an escape
        // sequence and a tab or a line break ends the value
        String text = String.valueOf(value)
                .replace("\\", "\\\\")
                .replace("\t", "\\t")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
        parameters.put(name, text);
        return "{" + name + ":" + type + "}";
    }

    private static String formatKey(String key) {
        return "`" + key.replace("\\", "\\\\").replace("`", "\\`") + "`";
    }

    private String mapBinaryOperation(String left, String operator, String right) {
        return "(" + String.join(" ", left, operator, right) + ")";
    }

    private String mapIsNull(String key) {
        return mapUnaryOperation(key, "IS NULL");
    }

    private String mapUnaryOperation(String firstEle, String secondEle) {
        return "(" + String.join(" ", firstEle, secondEle) + ")";
    }
}
