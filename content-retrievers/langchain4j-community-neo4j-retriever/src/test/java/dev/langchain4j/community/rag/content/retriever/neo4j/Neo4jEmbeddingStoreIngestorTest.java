package dev.langchain4j.community.rag.content.retriever.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import dev.langchain4j.community.store.embedding.ParentChildEmbeddingStoreIngestor;
import dev.langchain4j.community.store.embedding.neo4j.HypotheticalQuestionGraphIngestor;
import dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStore;
import dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStoreIngestor;
import dev.langchain4j.community.store.embedding.neo4j.ParentChildGraphIngestor;
import dev.langchain4j.community.store.embedding.neo4j.SummaryGraphIngestor;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentByRegexSplitter;
import dev.langchain4j.data.document.splitter.DocumentBySentenceSplitter;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.rag.query.Query;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;

@ExtendWith(MockitoExtension.class)
public class Neo4jEmbeddingStoreIngestorTest extends Neo4jEmbeddingStoreIngestorBaseTest {

    @Mock
    private ChatModel chatLanguageModel;

    @Test
    public void testBasicRetriever() {
        Document parentDoc = getDocumentMiscTopics();

        // Child splitter: splits into sentences using OpenNLP
        final String expectedQuery = "\\n\\n";
        int maxSegmentSize = 250;
        DocumentSplitter splitter = new DocumentByRegexSplitter(expectedQuery, expectedQuery, maxSegmentSize, 0);

        final ParentChildEmbeddingStoreIngestor ingestor = ParentChildEmbeddingStoreIngestor.builder()
                .documentSplitter(splitter)
                .embeddingStore(embeddingStore)
                .embeddingModel(embeddingModel)
                .build();

        ingestor.ingest(parentDoc);

        // Query and validate results
        final String retrieveQuery = "fundamental theory";
        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingStore(embeddingStore)
                .maxResults(1)
                .minScore(0.4)
                .build();
        List<Content> results = retriever.retrieve(Query.from(retrieveQuery));
        commonResults(results, retrieveQuery);
    }

    @Test
    public void testRetrieverWithChatModel() {

        final Neo4jEmbeddingStore neo4jEmbeddingStore = Neo4jEmbeddingStore.builder()
                .driver(driver)
                .retrievalQuery(CUSTOM_RETRIEVAL)
                .entityCreationQuery(CUSTOM_CREATION_QUERY)
                .label("Chunk")
                .indexName("chunk_embedding_index")
                .dimension(384)
                .build();

        when(chatLanguageModel.chat(anyList()))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.aiMessage("Naruto"))
                        .build());

        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingModel(embeddingModel)
                .embeddingStore(neo4jEmbeddingStore)
                .maxResults(2)
                .minScore(0.4)
                .build();

        Document parentDoc = getDocumentMiscTopics();

        // Child splitter: splits into sentences using OpenNLP
        final String expectedQuery = "\\n\\n";
        int maxSegmentSize = 250;
        DocumentSplitter splitter = new DocumentByRegexSplitter(expectedQuery, expectedQuery, maxSegmentSize, 0);

        final Neo4jEmbeddingStoreIngestor ingestor = Neo4jEmbeddingStoreIngestor.builder()
                .documentSplitter(splitter)
                .embeddingStore(neo4jEmbeddingStore)
                .embeddingModel(embeddingModel)
                .driver(driver)
                .query("CREATE (:MainDoc $metadata)")
                .questionModel(chatLanguageModel)
                .userPrompt("mock prompt user")
                .systemPrompt("mock prompt system")
                .build();
        ingestor.ingest(parentDoc);
        final String retrieveQuery = "naruto";
        List<Content> results = retriever.retrieve(Query.from(retrieveQuery));
        commonResults(results, retrieveQuery);
    }

    @Test
    void testRetrieverWithCustomRetrievalAndEmbeddingCreationQuery() {

        final Neo4jEmbeddingStore neo4jEmbeddingStore = Neo4jEmbeddingStore.builder()
                .driver(driver)
                .retrievalQuery(CUSTOM_RETRIEVAL)
                .entityCreationQuery(CUSTOM_CREATION_QUERY)
                .label("Chunk")
                .indexName("chunk_embedding_index")
                .dimension(384)
                .build();

        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingModel(embeddingModel)
                .maxResults(5)
                .minScore(0.4)
                .embeddingStore(neo4jEmbeddingStore)
                .build();

        Document doc = getDocumentAI();

        // MainDoc splitter splits on paragraphs (double newlines)
        final String expectedQuery = "\\n\\n";
        int maxSegmentSize = 250;
        DocumentSplitter parentSplitter = new DocumentByRegexSplitter(expectedQuery, expectedQuery, maxSegmentSize, 0);

        // Child splitter splits on periods (sentences)
        final String expectedQueryChild = "\\. ";
        DocumentSplitter childSplitter = new DocumentByRegexSplitter(expectedQueryChild, expectedQuery, 150, 0);

        // Ingest the document into Neo4j as parent-child nodes
        final Neo4jEmbeddingStoreIngestor ingestor = Neo4jEmbeddingStoreIngestor.builder()
                .documentSplitter(parentSplitter)
                .documentChildSplitter(childSplitter)
                .driver(driver)
                .query("CREATE (:MainDoc $metadata)")
                .embeddingStore(neo4jEmbeddingStore)
                .embeddingModel(embeddingModel)
                .build();

        ingestor.ingest(doc);

        final String retrieveQuery = "Machine Learning";
        List<Content> results = retriever.retrieve(Query.from(retrieveQuery));
        assertBestParentFirst(results, "machine learning (ml)", "artificial intelligence (ai)");
    }

    @Test
    void testRetrieverWithCustomRetrievalAndEmbeddingCreationQueryMainDocIdAndParams() {
        String customCreationQuery = """
                UNWIND $rows AS row
                MATCH (p:MainDoc {customParentId: $customParentId})
                CREATE (p)-[:REFERS_TO]->(u:%1$s {%2$s: row.%2$s})
                SET u += row.%3$s
                WITH row, u
                CALL db.create.setNodeVectorProperty(u, $embeddingProperty, row.%4$s)
                RETURN count(*)""";
        final Neo4jEmbeddingStore neo4jEmbeddingStore = Neo4jEmbeddingStore.builder()
                .driver(driver)
                .retrievalQuery(CUSTOM_RETRIEVAL)
                .entityCreationQuery(customCreationQuery)
                .label("Chunk")
                .indexName("chunk_embedding_index")
                .dimension(384)
                .build();

        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingModel(embeddingModel)
                .maxResults(5)
                .minScore(0.4)
                .embeddingStore(neo4jEmbeddingStore)
                .build();

        Document doc = getDocumentAI();

        // MainDoc splitter splits on paragraphs (double newlines)
        final String expectedQuery = "\\n\\n";
        int maxSegmentSize = 250;
        DocumentSplitter parentSplitter = new DocumentByRegexSplitter(expectedQuery, expectedQuery, maxSegmentSize, 0);

        // Child splitter splits on periods (sentences)
        final String expectedQueryChild = "\\. ";
        DocumentSplitter childSplitter =
                new DocumentByRegexSplitter(expectedQueryChild, expectedQuery, maxSegmentSize, 0);

        final Neo4jEmbeddingStoreIngestor ingestor = Neo4jEmbeddingStoreIngestor.builder()
                .documentSplitter(parentSplitter)
                .documentChildSplitter(childSplitter)
                .driver(driver)
                .query("CREATE (:MainDoc $metadata)")
                .parentIdKey("customParentId")
                .params(Map.of("customMainDocId", "foo", "bar", 1))
                .embeddingStore(neo4jEmbeddingStore)
                .embeddingModel(embeddingModel)
                .build();
        // Index the document into Neo4j as parent-child nodes
        ingestor.ingest(doc);

        final String retrieveQuery = "Machine Learning";
        List<Content> results = retriever.retrieve(Query.from(retrieveQuery));
        assertBestParentFirst(results, "machine learning (ml)", "artificial intelligence (ai)");
    }

    @Test
    void testRetrieverWithCustomRetrievalAndEmbeddingCreationQueryAndPreInsertedData() {

        final Neo4jEmbeddingStore neo4jEmbeddingStore = Neo4jEmbeddingStore.builder()
                .driver(driver)
                .retrievalQuery(CUSTOM_RETRIEVAL)
                .entityCreationQuery(CUSTOM_CREATION_QUERY)
                .label("Chunk")
                .indexName("chunk_embedding_index")
                .dimension(384)
                .build();

        seedMainDocAndChildData();

        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingModel(embeddingModel)
                .maxResults(5)
                .minScore(0.6)
                .embeddingStore(neo4jEmbeddingStore)
                .build();

        // Act
        List<Content> results = retriever.retrieve(new Query("quantum physics"));

        // Assert
        assertEquals(1, results.size());
        Content parent = results.get(0);

        assertTrue(parent.textSegment().text().contains("quantum physics"));
        assertEquals("science", parent.textSegment().metadata().getString("source"));
    }

    @Test
    public void testSummaryGraphIngestor() {

        when(chatLanguageModel.chat(anyList()))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.aiMessage("Machine Learning (ML) is a subset of AI"))
                        .build());

        summaryGraphIngestorCommon(chatLanguageModel);
    }

    @Test
    public void testHypotheticalQuestionIngestor() {

        when(chatLanguageModel.chat(anyList()))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.aiMessage("Who is John Doe?"))
                        .build());

        hypotheticalQuestionIngestorCommon(chatLanguageModel);
    }

    @Test
    void testHypotheticalQuestionIngestorWithDefaultStore() {
        when(chatLanguageModel.chat(anyList()))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.aiMessage("Who is John Doe?"))
                        .build());

        HypotheticalQuestionGraphIngestor.builder()
                .embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(new DocumentBySentenceSplitter(100, 0))
                .questionModel(chatLanguageModel)
                .build()
                .ingest(getDocumentMiscTopics());

        try (Session session = driver.session()) {
            int chunks = session.run("MATCH (p:QuestionChunk) RETURN count(p) AS count")
                    .single()
                    .get("count")
                    .asInt();
            int chunksWithQuestion = session.run("""
                            MATCH (p:QuestionChunk)-[:HAS_QUESTION]->(q:Child)
                            WHERE q.embedding IS NOT NULL AND q.text IS NOT NULL
                            RETURN count(DISTINCT p) AS count""").single().get("count").asInt();

            assertThat(chunks).isGreaterThan(1);
            assertThat(chunksWithQuestion).isEqualTo(chunks);
        }
    }

    @Test
    void shouldLinkEachChildToItsOwnParentWithChildSplitter() {
        ParentChildGraphIngestor.builder()
                .embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(new DocumentByRegexSplitter("\\n\\n", "\n\n", 100, 0))
                .documentChildSplitter(new DocumentBySentenceSplitter(60, 0))
                .build()
                .ingest(getDocumentMiscTopics());

        assertEachChildIsLinkedToItsOwnParent("ParentChunk", "HAS_CHILD");
    }

    @Test
    void shouldLinkEachChildToItsOwnParentWithoutChildSplitter() {
        // without a question model, the parent keeps the text of its segment
        SummaryGraphIngestor.builder()
                .embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(new DocumentByRegexSplitter("\\n\\n", "\n\n", 100, 0))
                .build()
                .ingest(getDocumentMiscTopics());

        assertEachChildIsLinkedToItsOwnParent("SummaryChunk", "HAS_SUMMARY");
    }

    @Test
    void shouldLinkChildrenWithCustomParentIdKey() {
        ingestWithCustomParentIdKey(ParentChildGraphIngestor.builder());
        assertEachChildIsLinkedToItsOwnParent("ParentChunk", "HAS_CHILD");

        ingestWithCustomParentIdKey(SummaryGraphIngestor.builder());
        assertEachChildIsLinkedToItsOwnParent("SummaryChunk", "HAS_SUMMARY");

        ingestWithCustomParentIdKey(HypotheticalQuestionGraphIngestor.builder());
        assertEachChildIsLinkedToItsOwnParent("QuestionChunk", "HAS_QUESTION");
    }

    private static void ingestWithCustomParentIdKey(Neo4jEmbeddingStoreIngestor.Builder builder) {
        builder.embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(new DocumentByRegexSplitter("\\n\\n", "\n\n", 100, 0))
                .parentIdKey("customParentId")
                .build()
                .ingest(getDocumentMiscTopics());
    }

    @Test
    public void testParentChildRetriever() {
        EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();

        int maxSegmentSize = 250;

        // Parent splitter: splits on paragraphs (double newlines)
        final String expectedQuery = "\\n\\n";
        DocumentSplitter parentSplitter = new DocumentByRegexSplitter(expectedQuery, expectedQuery, maxSegmentSize, 0);

        // Child splitter: splits into sentences using OpenNLP
        DocumentSplitter childSplitter = new DocumentBySentenceSplitter(maxSegmentSize, 0);

        // Ingest the document into Neo4j as parent-child nodes
        Neo4jEmbeddingStoreIngestor ingestor = ParentChildGraphIngestor.builder()
                .embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(parentSplitter)
                .documentChildSplitter(childSplitter)
                .build();

        Document document = getDocumentAI();
        ingestor.ingest(document);

        EmbeddingStoreContentRetriever retriever = getEmbeddingStoreContentRetriever(ingestor);
        List<Content> results = retriever.retrieve(Query.from("What is Machine Learning?"));
        assertBestParentFirst(results, "machine learning (ml)", "artificial intelligence (ai)");
    }

    /**
     * Each paragraph of the document is a parent, so all of them are found through their own children.
     */
    private static void assertBestParentFirst(List<Content> results, String... parentTexts) {
        assertThat(results).hasSameSizeAs(parentTexts);
        for (int i = 0; i < parentTexts.length; i++) {
            assertThat(results.get(i).textSegment().text()).startsWithIgnoringCase(parentTexts[i]);
            assertEquals(
                    "Wikipedia link", results.get(i).textSegment().metadata().getString("source"));
            assertEquals(
                    "https://example.com/ai",
                    results.get(i).textSegment().metadata().getString("url"));
        }
    }

    private static void assertEachChildIsLinkedToItsOwnParent(String parentLabel, String relationshipType) {
        try (Session session = driver.session()) {
            List<Record> parents = session.run(
                            "MATCH (p:%s) RETURN p.text AS parent, [(p)-[:%s]->(c) | c.text] AS children"
                                    .formatted(parentLabel, relationshipType))
                    .list();

            assertThat(parents).hasSizeGreaterThan(1).allSatisfy(row -> {
                String parent = row.get("parent").asString();
                assertThat(row.get("children").asList(Value::asString))
                        .isNotEmpty()
                        .allSatisfy(child -> assertThat(parent).contains(child));
            });
        }
    }

    protected static void summaryGraphIngestorCommon(ChatModel chatModel) {
        int maxSegmentSize = 250;
        DocumentSplitter parentSplitter = new DocumentBySentenceSplitter(maxSegmentSize, 0);

        // Ingest the document into Neo4j as chunk-summary nodes
        final Neo4jEmbeddingStoreIngestor ingestor = SummaryGraphIngestor.builder()
                .driver(driver)
                .embeddingModel(embeddingModel)
                .questionModel(chatModel)
                .documentSplitter(parentSplitter)
                .build();

        Document document = getDocumentAI();

        ingestor.ingest(document);

        final EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingModel(embeddingModel)
                .maxResults(5)
                .minScore(0.6)
                .embeddingStore(ingestor.getEmbeddingStore())
                .build();
        // Query and validate results
        List<Content> results = retriever.retrieve(Query.from("What is Machine Learning?"));

        assertFalse(results.isEmpty(), "Should retrieve at least one parent document");

        Content result = results.get(0);
        assertTrue(result.textSegment().text().toLowerCase().contains("machine learning"));
        assertThat(result.textSegment().metadata().getString("url")).isEqualTo("https://example.com/ai");
    }

    protected static void hypotheticalQuestionIngestorCommon(ChatModel chatModel) {

        // Splits into sentences using OpenNLP
        DocumentSplitter splitter = new DocumentBySentenceSplitter(100, 0);

        // Ingest the document into Neo4j as chunk-question nodes
        Neo4jEmbeddingStoreIngestor ingestor = HypotheticalQuestionGraphIngestor.builder()
                .embeddingModel(embeddingModel)
                .driver(driver)
                .documentSplitter(splitter)
                .questionModel(chatModel)
                .embeddingStore(embeddingStore)
                .build();

        Document document = getDocumentMiscTopics();
        ingestor.ingest(document);

        final EmbeddingStoreContentRetriever retriever = getEmbeddingStoreContentRetriever(ingestor);
        List<Content> results = retriever.retrieve(Query.from("Who is John Doe?"));

        assertFalse(results.isEmpty(), "Should retrieve at least one parent document");

        Content result = results.get(0);

        assertThat(result.textSegment().text().toLowerCase()).containsIgnoringWhitespaces("super saiyan");
        assertEquals("Wikipedia link", result.textSegment().metadata().getString("source"));
        assertEquals("https://example.com/ai", result.textSegment().metadata().getString("url"));
    }
}
