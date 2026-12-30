package dev.langchain4j.community.store.memory.chat.neo4j;

import static dev.langchain4j.community.store.memory.chat.neo4j.Neo4jUtils.functionDef;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotEmpty;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;
import static org.neo4j.cypherdsl.core.Cypher.anyNode;
import static org.neo4j.cypherdsl.core.Cypher.match;
import static org.neo4j.cypherdsl.core.Cypher.merge;
import static org.neo4j.cypherdsl.core.Cypher.name;
import static org.neo4j.cypherdsl.core.Cypher.node;
import static org.neo4j.cypherdsl.core.Cypher.parameter;
import static org.neo4j.cypherdsl.core.Cypher.raw;
import static org.neo4j.cypherdsl.core.FunctionInvocation.create;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.neo4j.cypherdsl.core.AliasedExpression;
import org.neo4j.cypherdsl.core.Cypher;
import org.neo4j.cypherdsl.core.FunctionInvocation;
import org.neo4j.cypherdsl.core.NamedPath;
import org.neo4j.cypherdsl.core.Node;
import org.neo4j.cypherdsl.core.Relationship;
import org.neo4j.cypherdsl.core.RelationshipChain;
import org.neo4j.cypherdsl.core.RelationshipPattern;
import org.neo4j.cypherdsl.core.Statement;
import org.neo4j.cypherdsl.core.renderer.Renderer;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.exceptions.Neo4jException;

public class Neo4jChatMemoryStore implements ChatMemoryStore {

    public static final String DEFAULT_MEMORY_LABEL = "Memory";
    public static final String DEFAULT_MESSAGE_LABEL = "Message";
    public static final String DEFAULT_LAST_REL_TYPE = "LAST_MESSAGE";
    public static final String DEFAULT_REL_TYPE_NEXT = "NEXT";
    public static final String DEFAULT_ID_PROP = "id";
    public static final String DEFAULT_MESSAGE_PROP = "message";
    public static final String DEFAULT_DATABASE_NAME = "neo4j";
    public static final int DEFAULT_SIZE_VALUE = 10;

    private final Driver driver;
    private final SessionConfig config;
    private final String memoryLabel;
    private final String messageLabel;
    private final String lastMessageRelType;
    private final String nextMessageRelType;
    private final String idProperty;
    private final String messageProperty;
    private final int size;

    /**
     * Creates an instance of Neo4jChatMemoryStore
     *
     * @param driver             the {@link Driver} (required)
     * @param config             the {@link SessionConfig}  (optional, default is `SessionConfig.forDatabase(`databaseName`)`)
     * @param memoryLabel        the node label to be used for the memory ID (default: "Memory")
     * @param messageLabel       the node label to be used for the message (default: "Message")
     * @param idProperty         the optional memory ID property name of the node (default: "id")
     * @param messageProperty    the property name to be used for the message text (default: "message")
     * @param lastMessageRelType the relationship type to be used to store the last message (default: "LAST_MESSAGE")
     * @param nextMessageRelType the relationship type to be used to store the next messages (default: "NEXT")
     * @param databaseName       the optional database name (default: "neo4j")
     * @param size               the optional message size to be retrieved from {@link Neo4jChatMemoryStore#getMessages(Object)}} (default: 10)
     *                           If the size is 0 or negative, all messages will be retrieved
     */
    public Neo4jChatMemoryStore(
            Driver driver,
            SessionConfig config,
            String memoryLabel,
            String messageLabel,
            String lastMessageRelType,
            String nextMessageRelType,
            String idProperty,
            String messageProperty,
            String databaseName,
            Integer size) {
        /* required configs */
        this.driver = ensureNotNull(driver, "driver");

        /* optional configs */
        String dbName = getOrDefault(databaseName, DEFAULT_DATABASE_NAME);
        this.config = getOrDefault(config, SessionConfig.forDatabase(dbName));
        this.memoryLabel = getOrDefault(memoryLabel, DEFAULT_MEMORY_LABEL);
        this.messageLabel = getOrDefault(messageLabel, DEFAULT_MESSAGE_LABEL);
        this.lastMessageRelType = getOrDefault(lastMessageRelType, DEFAULT_LAST_REL_TYPE);
        this.nextMessageRelType = getOrDefault(nextMessageRelType, DEFAULT_REL_TYPE_NEXT);
        this.idProperty = getOrDefault(idProperty, DEFAULT_ID_PROP);
        this.messageProperty = getOrDefault(messageProperty, DEFAULT_MESSAGE_PROP);
        this.size = getOrDefault(size, DEFAULT_SIZE_VALUE);
    }

    public static Builder builder() {
        return new Builder();
    }

    private void createSessionNode(Object memoryId) {
        try (var session = session()) {
            /*
            Build a: MERGE (s:<memoryLabel> {<idProperty>: $memoryId})
             */
            Map<String, Object> params = Map.of("label", memoryLabel, "window", size, "memoryId", memoryId);
            String query = merge(node(memoryLabel).withProperties(idProperty, parameter("memoryId")))
                    .build()
                    .getCypher();
            session.run(query, params);
        } catch (Neo4jException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public List<ChatMessage> getMessages(Object memoryIdObj) {
        String memoryId = toMemoryIdString(memoryIdObj);
        try (var session = session()) {

            String windowPar = this.size < 1 ? "" : Long.toString(this.size);
            Map<String, Object> params = Map.of("label", memoryLabel, "window", windowPar, "memoryId", memoryId);

            Statement statement = buildHistoryQuery();
            String cypher = Renderer.getDefaultRenderer().render(statement);

            return session.run(cypher, params).stream()
                    .map(i -> i.get("msg").asString(null))
                    .filter(Objects::nonNull)
                    .map(ChatMessageDeserializer::messageFromJson)
                    .toList();
        } catch (Neo4jException e) {
            throw new RuntimeException(e);
        }
    }

    public Statement buildHistoryQuery() {
        // Nodes
        Node firstNode = Cypher.node(memoryLabel).named("s");
        Node lastNode = Cypher.anyNode().named("lastNode");

        // Path pattern
        Relationship relationship = lastNode.relationshipFrom(Cypher.anyNode(), nextMessageRelType);
        RelationshipPattern pathRel = size < 1 ? relationship.min(0) : relationship.length(0, size);
        NamedPath p = Cypher.path("p").definedBy(pathRel);

        // Second MATCH + WITH + ORDER BY
        AliasedExpression pathLength = create(functionDef("length"), name("p")).as("length");

        // reverse(nodes(p)) AS node
        FunctionInvocation reverseNodes = create(functionDef("reverse"), create(functionDef("nodes"), name("p")));

        /*
        Build a
        MATCH (s:<memoryLabel>)-[:<lastMessageRelType>]->(lastNode)
        WHERE s.<idProperty> = $memoryId MATCH p=(lastNode)<-[:<nextMessageRelType>*0..<size>]-()
        WITH p, length(p) AS length
        ORDER BY length DESC LIMIT 1
        UNWIND reverse(nodes(p)) AS node
        RETURN node.<messageProperty> AS msg
         */
        return match(firstNode.relationshipTo(lastNode, lastMessageRelType))
                .where(firstNode.property(idProperty).isEqualTo(parameter("memoryId")))
                .match(p)
                .with(p, pathLength)
                .orderBy(name("length"))
                .descending()
                .limit(1)
                .unwind(reverseNodes)
                .as("node")
                .returning(name("node").property(messageProperty).as("msg"))
                .build();
    }

    @Override
    public void updateMessages(Object memoryIdObj, List<ChatMessage> messages) {
        String memoryId = toMemoryIdString(memoryIdObj);

        ensureNotEmpty(messages, "messages");
        List<String> messagesValues =
                messages.stream().map(ChatMessageSerializer::messageToJson).toList();

        createSessionNode(memoryId);

        try (var session = session()) {
            /*
            build a
            MATCH (s:<memoryLabel>) WHERE s.<idProperty> = $memoryId
            SET s.<idProperty> = $memoryId
            WITH s
            OPTIONAL MATCH (s)-[:<lastMessageRelType>]->()<-[:<nextMessageRelType>*0..]-(earlier)
            DETACH DELETE earlier
            WITH DISTINCT s
            UNWIND range(0, size($messages) - 1) AS position
            CREATE (node:<messageLabel> {<messageProperty>: $messages[position]})
            WITH s, node ORDER BY position
            WITH s, collect(node) AS nodes, last(collect(node)) AS new
            CREATE (s)-[:<lastMessageRelType>]->(new)
            WITH nodes
            UNWIND range(1, size(nodes) - 1) AS position
            WITH nodes[position - 1] AS previous, nodes[position] AS next
            CREATE (previous)-[:<nextMessageRelType>]->(next)

            The SET changes nothing, but it locks the memory: a parallel update waits, and then replaces these messages.
            Without it, both would add their messages, and getMessages would only find those of one update
             */
            Node s = node(memoryLabel).named("s");
            Node earlier = anyNode().named("earlier");
            Node messageNode =
                    node(messageLabel).named("node").withProperties(messageProperty, raw("$messages[position]"));
            Node newNode = anyNode().named("new");
            Node previous = anyNode().named("previous");
            Node next = anyNode().named("next");
            String query = match(s).where(s.property(idProperty).isEqualTo(parameter("memoryId")))
                    .set(s.property(idProperty).to(parameter("memoryId")))
                    .with(s)
                    .optionalMatch(storedMessages(s, earlier))
                    .detachDelete(earlier)
                    .withDistinct(s)
                    .unwind(raw("range(0, size($messages) - 1)"))
                    .as("position")
                    .create(messageNode)
                    .with(s, messageNode)
                    .orderBy(name("position"))
                    .ascending()
                    .with(
                            s,
                            raw("collect(node)").as("nodes"),
                            raw("last(collect(node))").as("new"))
                    .create(s.relationshipTo(newNode, lastMessageRelType))
                    .with(name("nodes"))
                    .unwind(raw("range(1, size(nodes) - 1)"))
                    .as("position")
                    .with(
                            raw("nodes[position - 1]").as("previous"),
                            raw("nodes[position]").as("next"))
                    .create(previous.relationshipTo(next, nextMessageRelType))
                    .build()
                    .getCypher();

            Map<String, Object> params = Map.of("memoryId", memoryId, "messages", messagesValues);

            session.run(query, params);
        }
    }

    @Override
    public void deleteMessages(Object memoryIdObj) {
        String memoryId = toMemoryIdString(memoryIdObj);
        try (var session = session()) {
            /*
            build a:
            MATCH (s:<memoryLabel>) WHERE s.<idProperty> = $memoryId
            SET s.<idProperty> = $memoryId
            WITH s
            OPTIONAL MATCH (s)-[:<lastMessageRelType>]->()<-[:<nextMessageRelType>*0..]-(message)
            DETACH DELETE s, message

            The SET locks the memory before its messages, like updateMessages does: otherwise the two could deadlock
             */
            Node s = node(memoryLabel).named("s");
            Node message = anyNode().named("message");
            String query = match(s).where(s.property(idProperty).isEqualTo(parameter("memoryId")))
                    .set(s.property(idProperty).to(parameter("memoryId")))
                    .with(s)
                    .optionalMatch(storedMessages(s, message))
                    .detachDelete(s, message)
                    .build()
                    .getCypher();

            session.run(query, Map.of("memoryId", memoryId));

        } catch (Neo4jException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Matches each message of a memory: the last one, and all which lead to it. Earlier versions of this store added all
     * the messages again on each update, so more than one path can lead to the last message.
     */
    private RelationshipChain storedMessages(Node memory, Node message) {
        return memory.relationshipTo(anyNode(), lastMessageRelType)
                .relationshipFrom(message, nextMessageRelType)
                .min(0);
    }

    private static String toMemoryIdString(Object memoryId) {
        boolean isNullOrEmpty = memoryId == null || memoryId.toString().trim().isEmpty();
        if (isNullOrEmpty) {
            throw new IllegalArgumentException("memoryId cannot be null or empty");
        }
        return memoryId.toString();
    }

    private Session session() {
        return this.driver.session(this.config);
    }

    public static class Builder {
        private Driver driver;
        private SessionConfig config;
        private String memoryLabel;
        private String messageLabel;
        private String lastMessageRelType;
        private String nextMessageRelType;
        private String idProperty;
        private String messageProperty;
        private String databaseName;
        private Integer size;

        /**
         * @param driver the {@link Driver} (required)
         */
        public Builder driver(Driver driver) {
            this.driver = driver;
            return this;
        }

        /**
         * @param config the {@link SessionConfig}  (optional, default is `SessionConfig.forDatabase(`databaseName`)`)
         */
        public Builder config(SessionConfig config) {
            this.config = config;
            return this;
        }

        /**
         * @param memoryLabel the node label to be used for the memory ID (default: "Memory")
         */
        public Builder memoryLabel(String memoryLabel) {
            this.memoryLabel = memoryLabel;
            return this;
        }

        /**
         * @param messageLabel the node label to be used for the message (default: "Message")
         */
        public Builder messageLabel(String messageLabel) {
            this.messageLabel = messageLabel;
            return this;
        }

        /**
         * @param idProperty the optional memory ID property name of the node (default: "id")
         */
        public Builder idProperty(String idProperty) {
            this.idProperty = idProperty;
            return this;
        }

        /**
         * @param messageProperty the property name to be used for the message text (default: "message")
         */
        public Builder messageProperty(String messageProperty) {
            this.messageProperty = messageProperty;
            return this;
        }

        /**
         * @param lastMessageRelType the relationship type to be used to store the last message (default: "LAST_MESSAGE")
         */
        public Builder lastMessageRelType(String lastMessageRelType) {
            this.lastMessageRelType = lastMessageRelType;
            return this;
        }

        /**
         * @param nextMessageRelType the relationship type to be used to store the next messages (default: "NEXT")
         */
        public Builder nextMessageRelType(String nextMessageRelType) {
            this.nextMessageRelType = nextMessageRelType;
            return this;
        }

        /**
         * @param databaseName the optional database name (default: "neo4j")
         */
        public Builder databaseName(String databaseName) {
            this.databaseName = databaseName;
            return this;
        }

        /**
         * @param size the optional message size to be retrieved from {@link Neo4jChatMemoryStore#getMessages(Object)}} (default: 10)
         *             If the size is 0 or negative, all messages will be retrieved
         */
        public Builder size(Integer size) {
            this.size = size;
            return this;
        }

        /**
         * Creates an instance a {@link Driver}, starting from uri, user and password
         *
         * @param uri      the Bolt URI to a Neo4j instance
         * @param user     the Neo4j instance's username
         * @param password the Neo4j instance's password
         */
        public Builder withBasicAuth(String uri, String user, String password) {
            this.driver = GraphDatabase.driver(uri, AuthTokens.basic(user, password));
            return this;
        }

        public Neo4jChatMemoryStore build() {
            return new Neo4jChatMemoryStore(
                    driver,
                    config,
                    memoryLabel,
                    messageLabel,
                    lastMessageRelType,
                    nextMessageRelType,
                    idProperty,
                    messageProperty,
                    databaseName,
                    size);
        }
    }
}
