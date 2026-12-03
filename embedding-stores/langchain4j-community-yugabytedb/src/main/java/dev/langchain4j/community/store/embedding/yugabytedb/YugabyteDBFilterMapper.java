package dev.langchain4j.community.store.embedding.yugabytedb;

import static java.lang.String.format;

import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.*;
import dev.langchain4j.store.embedding.filter.logical.And;
import dev.langchain4j.store.embedding.filter.logical.Not;
import dev.langchain4j.store.embedding.filter.logical.Or;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Abstract base class for mapping filters to SQL WHERE clauses in YugabyteDB.
 * <p>
 * Provides common filter mapping functionality while allowing specific implementations
 * for different metadata storage modes (COLUMN_PER_KEY, COMBINED_JSON, COMBINED_JSONB).
 */
abstract class YugabyteDBFilterMapper {

    static final Map<Class<?>, String> SQL_TYPE_MAP = Map.of(
            Integer.class, "int",
            Long.class, "bigint",
            Float.class, "float",
            Double.class, "float8",
            String.class, "text",
            UUID.class, "uuid",
            Boolean.class, "boolean",
            Object.class, "text");

    WhereClause map(Filter filter) {
        List<String> parameters = new ArrayList<>();
        String sql = map(filter, parameters);
        return new WhereClause(sql, parameters);
    }

    private String map(Filter filter, List<String> parameters) {
        if (filter instanceof ContainsString string) {
            return mapContains(string, parameters);
        } else if (filter instanceof IsEqualTo to3) {
            return mapEqual(to3, parameters);
        } else if (filter instanceof IsNotEqualTo to2) {
            return mapNotEqual(to2, parameters);
        } else if (filter instanceof IsGreaterThan than1) {
            return mapGreaterThan(than1, parameters);
        } else if (filter instanceof IsGreaterThanOrEqualTo to1) {
            return mapGreaterThanOrEqual(to1, parameters);
        } else if (filter instanceof IsLessThan than) {
            return mapLessThan(than, parameters);
        } else if (filter instanceof IsLessThanOrEqualTo to) {
            return mapLessThanOrEqual(to, parameters);
        } else if (filter instanceof IsIn in1) {
            return mapIn(in1, parameters);
        } else if (filter instanceof IsNotIn in) {
            return mapNotIn(in, parameters);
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

    private String mapContains(ContainsString containsString, List<String> parameters) {
        String key =
                formatKey(containsString.key(), containsString.comparisonValue().getClass());
        return format(
                "(%s is not null and position(%s in %s) > 0)",
                key, formatValue(containsString.comparisonValue(), parameters), key);
    }

    private String mapEqual(IsEqualTo isEqualTo, List<String> parameters) {
        String key = formatKey(isEqualTo.key(), isEqualTo.comparisonValue().getClass());
        return format("(%s is not null and %s = %s)", key, key, formatValue(isEqualTo.comparisonValue(), parameters));
    }

    private String mapNotEqual(IsNotEqualTo isNotEqualTo, List<String> parameters) {
        String key =
                formatKey(isNotEqualTo.key(), isNotEqualTo.comparisonValue().getClass());
        return format("(%s is null or %s != %s)", key, key, formatValue(isNotEqualTo.comparisonValue(), parameters));
    }

    private String mapGreaterThan(IsGreaterThan isGreaterThan, List<String> parameters) {
        return format(
                "%s > %s",
                formatKey(isGreaterThan.key(), isGreaterThan.comparisonValue().getClass()),
                formatValue(isGreaterThan.comparisonValue(), parameters));
    }

    private String mapGreaterThanOrEqual(IsGreaterThanOrEqualTo isGreaterThanOrEqualTo, List<String> parameters) {
        return format(
                "%s >= %s",
                formatKey(
                        isGreaterThanOrEqualTo.key(),
                        isGreaterThanOrEqualTo.comparisonValue().getClass()),
                formatValue(isGreaterThanOrEqualTo.comparisonValue(), parameters));
    }

    private String mapLessThan(IsLessThan isLessThan, List<String> parameters) {
        return format(
                "%s < %s",
                formatKey(isLessThan.key(), isLessThan.comparisonValue().getClass()),
                formatValue(isLessThan.comparisonValue(), parameters));
    }

    private String mapLessThanOrEqual(IsLessThanOrEqualTo isLessThanOrEqualTo, List<String> parameters) {
        return format(
                "%s <= %s",
                formatKey(
                        isLessThanOrEqualTo.key(),
                        isLessThanOrEqualTo.comparisonValue().getClass()),
                formatValue(isLessThanOrEqualTo.comparisonValue(), parameters));
    }

    private String mapIn(IsIn isIn, List<String> parameters) {
        return format(
                "%s in %s", formatKeyAsString(isIn.key()), formatValuesAsString(isIn.comparisonValues(), parameters));
    }

    private String mapNotIn(IsNotIn isNotIn, List<String> parameters) {
        String key = formatKeyAsString(isNotIn.key());
        return format(
                "(%s is null or %s not in %s)", key, key, formatValuesAsString(isNotIn.comparisonValues(), parameters));
    }

    private String mapAnd(And and, List<String> parameters) {
        return format("(%s and %s)", map(and.left(), parameters), map(and.right(), parameters));
    }

    private String mapNot(Not not, List<String> parameters) {
        return format("(not(%s))", map(not.expression(), parameters));
    }

    private String mapOr(Or or, List<String> parameters) {
        return format("(%s or %s)", map(or.left(), parameters), map(or.right(), parameters));
    }

    abstract String formatKey(String key, Class<?> valueType);

    abstract String formatKeyAsString(String key);

    private static String formatValue(Object value, List<String> parameters) {
        parameters.add(String.valueOf(value));
        return "?";
    }

    private static String formatValuesAsString(Collection<?> values, List<String> parameters) {
        return "(" + values.stream().map(v -> formatValue(v, parameters)).collect(Collectors.joining(",")) + ")";
    }
}
