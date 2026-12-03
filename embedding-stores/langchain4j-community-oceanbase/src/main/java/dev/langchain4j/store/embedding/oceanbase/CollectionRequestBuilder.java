package dev.langchain4j.store.embedding.oceanbase;

import static java.lang.String.format;

import dev.langchain4j.store.embedding.filter.Filter;

class CollectionRequestBuilder {

    static WhereClause buildWhereExpression(Filter filter, FieldDefinition fieldDefinition) {
        if (filter == null) {
            return null;
        }
        return OceanBaseMetadataFilterMapper.map(filter, fieldDefinition);
    }

    static String buildDeleteAllExpression(String idFieldName) {
        return format("%s != ''", idFieldName);
    }
}
