package dev.langchain4j.community.rag.content.retriever.lucene;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.community.rag.content.retriever.lucene.utility.TextEmbedding;
import dev.langchain4j.community.rag.content.retriever.lucene.utility.TextEmbeddingModel;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LuceneContentRetrieverTest {

    private Directory directory;
    private LuceneEmbeddingStore indexer;

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "Where can I find Baghdad? | Baghdad is the capital of Iraq.",
                "refund? | Our refund policy covers partial payments.",
                "refund policy! | Our refund policy covers partial payments.",
                "refund (partial | Our refund policy covers partial payments.",
                "refund [partial | Our refund policy covers partial payments.",
                "\"refund policy | Our refund policy covers partial payments.",
                "refund -partial | Our refund policy covers partial payments.",
                "refund AND shipping | Our refund policy covers partial payments.",
                "TCP/IP | TCP/IP is a family of network protocols.",
                "Problem: timeout | The error means that a timeout was reached."
            })
    void should_search_query_as_plain_text(String query, String expected) {

        LuceneContentRetriever contentRetriever =
                LuceneContentRetriever.builder().directory(directory).build();

        assertThat(retrieve(contentRetriever, query)).containsExactly(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"?", "???", "/", "( )", "!"})
    void should_return_nothing_when_query_has_no_terms(String query) {

        LuceneContentRetriever contentRetriever =
                LuceneContentRetriever.builder().directory(directory).build();

        assertThat(retrieve(contentRetriever, query)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "ref* | Our refund policy covers partial payments.",
                "refun? | Our refund policy covers partial payments.",
                "capital AND iraq | Baghdad is the capital of Iraq.",
                "family -capital | TCP/IP is a family of network protocols.",
                "id:doc4 | The error means that a timeout was reached."
            })
    void should_support_lucene_query_syntax_when_enabled(String query, String expected) {

        LuceneContentRetriever contentRetriever = LuceneContentRetriever.builder()
                .luceneQuerySyntax()
                .directory(directory)
                .build();

        assertThat(retrieve(contentRetriever, query)).containsExactly(expected);
    }

    @Test
    void should_still_search_by_embedding_when_query_has_too_many_terms() {

        TextEmbedding embedded = TextEmbedding.fromResource("hitDoc1.txt");
        indexer.add(embedded.embedding(), embedded.text());
        String query = IntStream.rangeClosed(0, IndexSearcher.getMaxClauseCount())
                .mapToObj(i -> "term" + i)
                .collect(Collectors.joining(" "));
        LuceneContentRetriever contentRetriever = LuceneContentRetriever.builder()
                .directory(directory)
                .embeddingModel(new TextEmbeddingModel(
                        new TextEmbedding("query", TextSegment.from(query), embedded.embedding())))
                .build();

        assertThat(retrieve(contentRetriever, query))
                .containsExactly(embedded.text().text());
    }

    @BeforeEach
    void setUp() {
        directory = DirectoryFactory.tempDirectory();
        indexer = LuceneEmbeddingStore.builder().directory(directory).build();
        indexer.add("doc1", null, TextSegment.from("Baghdad is the capital of Iraq."));
        indexer.add("doc2", null, TextSegment.from("Our refund policy covers partial payments."));
        indexer.add("doc3", null, TextSegment.from("TCP/IP is a family of network protocols."));
        indexer.add("doc4", null, TextSegment.from("The error means that a timeout was reached."));
    }

    @AfterEach
    void tearDown() throws Exception {
        directory.close();
    }

    private static List<String> retrieve(LuceneContentRetriever contentRetriever, String query) {
        List<Content> contents = contentRetriever.retrieve(Query.from(query));
        return contents.stream().map(content -> content.textSegment().text()).collect(Collectors.toList());
    }
}
