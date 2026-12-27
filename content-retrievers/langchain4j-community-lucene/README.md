# LangChain4J Full-text Content Retriever Using Apache Lucene

## About

[LangChain4j](https://docs.langchain4j.dev/) full-text content retriever using [Apache Lucene](https://lucene.apache.org/). See [RAG (Retrieval-Augmented Generation)](https://docs.langchain4j.dev/tutorials/rag/).

Retrieves content from Apache Lucene based on a full-text search, preserving `TextSegment` metadata. Includes CL100K token counts and similarity scores.

## Query Text

The text of a query is searched as plain text, so a question such as "Where is Baghdad?" can be passed as it is. To use the syntax of the Lucene `QueryParser`, with wildcards, field names and operators, build the retriever with `luceneQuerySyntax()`:

```java
LuceneContentRetriever contentRetriever = LuceneContentRetriever.builder()
        .directory(directory)
        .luceneQuerySyntax()
        .build();
```
