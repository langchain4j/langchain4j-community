package dev.langchain4j.community.store.embedding.yugabytedb;

import java.util.regex.Pattern;

/**
 * Filter mapper for COLUMN_PER_KEY metadata storage mode.
 * <p>
 * Maps filters to SQL WHERE clauses that work with individual metadata columns.
 * Each metadata key has its own dedicated column with proper SQL typing.
 */
class ColumnFilterMapper extends YugabyteDBFilterMapper {

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    @Override
    String formatKey(String key, Class<?> valueType) {
        return String.format("%s::%s", validateIdentifier(key), SQL_TYPE_MAP.get(valueType));
    }

    @Override
    String formatKeyAsString(String key) {
        return validateIdentifier(key);
    }

    private static String validateIdentifier(String key) {
        if (key == null || !SAFE_IDENTIFIER.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid metadata key: '" + key
                    + "'. Only letters, digits and underscores are allowed, and it must not start with a digit.");
        }
        return key;
    }
}
