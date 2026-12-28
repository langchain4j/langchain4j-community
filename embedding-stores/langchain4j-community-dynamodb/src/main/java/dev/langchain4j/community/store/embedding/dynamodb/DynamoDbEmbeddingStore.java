package dev.langchain4j.community.store.embedding.dynamodb;

import static dev.langchain4j.internal.CompletableFutureUtils.failOnThrow;
import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Exceptions.unwrapCompletionException;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.isNullOrEmpty;
import static dev.langchain4j.internal.Utils.randomUUID;
import static dev.langchain4j.internal.ValidationUtils.ensureNotEmpty;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;
import static dev.langchain4j.internal.ValidationUtils.ensureTrue;
import static java.util.Objects.isNull;
import static java.util.stream.Collectors.toList;

import dev.langchain4j.Experimental;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.AsyncNotSupportedException;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.RelevanceScore;
import dev.langchain4j.store.embedding.filter.Filter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.DeleteRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeTableRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeTableResponse;
import software.amazon.awssdk.services.dynamodb.model.DescribeTimeToLiveRequest;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.PutRequest;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.SearchResultItem;
import software.amazon.awssdk.services.dynamodb.model.SearchSchemaElement;
import software.amazon.awssdk.services.dynamodb.model.SearchSchemaElementType;
import software.amazon.awssdk.services.dynamodb.model.SearchVectorsRequest;
import software.amazon.awssdk.services.dynamodb.model.SearchVectorsResponse;
import software.amazon.awssdk.services.dynamodb.model.TableStatus;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveDescription;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveSpecification;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;
import software.amazon.awssdk.services.dynamodb.model.UpdateTimeToLiveRequest;
import software.amazon.awssdk.services.dynamodb.model.VectorAttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.VectorDistanceFunction;
import software.amazon.awssdk.services.dynamodb.model.VectorIndex;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

/**
 * An {@link EmbeddingStore} backed by Amazon DynamoDB's native vector search.
 *
 * <p>Each embedding is stored as a single DynamoDB item whose partition key is the embedding id.
 * The embedding vector is stored as a list of numbers under a configurable attribute, over which a
 * DynamoDB <em>vector index</em> performs the similarity search. The associated {@link TextSegment}
 * text is stored under {@link #DEFAULT_TEXT_METADATA_KEY} (configurable) and each metadata entry is
 * stored as its own top-level attribute.
 *
 * <p>DynamoDB vector search supports the {@code COSINE}, {@code EUCLIDEAN} and {@code DOT_PRODUCT}
 * distance functions and vectors up to 4096 dimensions. A single search returns at most 100 results
 * (the {@code TopK} limit), so {@code maxResults} is capped at 100.
 *
 * <h2>Metadata numbers</h2>
 *
 * <p>Integer and long metadata values are stored as native DynamoDB numbers. Float and double values
 * are stored as strings instead, because DynamoDB's Number type cannot represent subnormal magnitudes
 * (smaller than roughly {@code 1E-130}) and would reject values such as {@link Double#MIN_VALUE}. This
 * preserves the exact value and Java type on read-back. Equality filters on float and double metadata
 * work because filter values are encoded with the same scheme (see {@link DynamoDbAttributeCodec}).
 *
 * <p>Metadata keys must not collide with the configured key, vector, or text attribute names
 * (by default {@code id}, {@code embedding} and {@code _page_content}); such a collision throws
 * {@link IllegalArgumentException} on write.
 *
 * <h2>Filtering</h2>
 *
 * <p>DynamoDB vector search can filter results only on attributes declared in the vector index
 * search schema — the {@code HASH} key and {@code INLINE_FILTER} attributes — and only with equality.
 * Those attributes are fixed when the index is created, so to use metadata filters you must declare
 * them up front with {@link Builder#inlineFilterAttributes(List)} (each typed as a string) or
 * {@link Builder#inlineFilterAttributes(Map)} (to give a type per attribute). Only {@link dev.langchain4j.store.embedding.filter.comparison.IsEqualTo}
 * filters (optionally combined with {@code AND}) are supported.
 *
 * <p>An inline filter attribute must be typed {@code S} or {@code N}: string, {@code Float} and
 * {@code Double} metadata are stored as {@code S}, while {@code Integer} and {@code Long} metadata are
 * stored as {@code N}. Declaring an inline filter as {@code B} (binary) throws
 * {@link IllegalArgumentException} at build time, because metadata is never stored as binary. Boolean
 * metadata is stored as {@code BOOL}, which is not a valid attribute definition type, so it cannot be an
 * inline filter. Writing a metadata value whose type does not match its declared inline filter type also
 * throws {@link IllegalArgumentException}.
 *
 * <h2>Expiration (TTL)</h2>
 *
 * <p>Time to live is off by default. It is turned on by {@link Builder#ttlAttribute(String)},
 * {@link Builder#ttl(Duration)}, or both, and supports two ways of expiring items that can be combined:
 *
 * <ul>
 *   <li><b>Per item.</b> A segment carrying a metadata entry under the TTL attribute name (by default
 *       {@value #DEFAULT_TTL_ATTRIBUTE}) expires at that time. The value must be an {@code Integer} or
 *       {@code Long} Unix epoch <em>second</em>; epoch milliseconds, fractional numbers and non-numeric values
 *       are rejected with {@link IllegalArgumentException}. This entry is <em>consumed</em>: it is converted to the
 *       native expiry Number and not stored as ordinary metadata. With only {@link Builder#ttlAttribute(String)}
 *       set, items without such an entry never expire.</li>
 *   <li><b>Store-wide default.</b> With {@link Builder#ttl(Duration)} set, every item without its own
 *       expiry expires {@code ttl} after it is written.</li>
 * </ul>
 *
 * <p>The expiry is stored as a native DynamoDB Number, which is the type DynamoDB TTL requires. It round-trips
 * like any other metadata: a segment returned by {@link #search(EmbeddingSearchRequest)} carries its expiry as an
 * integral number ({@code Integer} or {@code Long}) under the TTL attribute name, so a segment read from the store
 * can be written back unchanged.
 *
 * <p>DynamoDB deletes expired items on a best-effort basis, typically within a few days of expiry. Because a
 * vector search cannot filter on a range, {@link #search(EmbeddingSearchRequest)} drops expired matches after
 * the search instead, so they are never returned even before DynamoDB deletes them. As a consequence, a search
 * can return fewer than {@code maxResults} matches while expired items are still in the table.
 *
 * <p>When {@link Builder#createTableIfNotExists(Boolean)} is {@code true} (the default), the store manages the
 * table: on the first write it creates the table if needed and, when TTL is on, enables DynamoDB TTL on the TTL
 * attribute, whether the store created the table or it already existed. This requires the
 * {@code dynamodb:DescribeTimeToLive} and {@code dynamodb:UpdateTimeToLive} permissions. Enabling TTL can take up
 * to an hour to take effect; until then the search-time filter still hides expired items. If TTL is already
 * enabled on a different attribute, the first write fails with {@link IllegalStateException}, because DynamoDB
 * allows a single TTL attribute per table. When {@code createTableIfNotExists} is {@code false}, the store never
 * changes the table and TTL must be enabled wherever the table is provisioned.
 *
 * <h2>Non-blocking search</h2>
 *
 * <p>{@link #searchAsync(EmbeddingSearchRequest)} uses a {@link DynamoDbAsyncClient}. The store creates it on the first
 * call, with the same region, credentials provider and timeout as the synchronous client. A store built with a custom
 * {@link Builder#dynamoDbClient(DynamoDbClient)} also needs a {@link Builder#dynamoDbAsyncClient(DynamoDbAsyncClient)},
 * because the settings of the custom client cannot be copied to another one.
 *
 * @see <a href="https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/">Amazon DynamoDB Documentation</a>
 * @see <a href="https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/TTL.html">DynamoDB Time to Live</a>
 */
public class DynamoDbEmbeddingStore implements EmbeddingStore<TextSegment>, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DynamoDbEmbeddingStore.class);

    /** Default metadata key under which the {@link TextSegment} text is stored. */
    public static final String DEFAULT_TEXT_METADATA_KEY = "_page_content";

    /** Default name of the item attribute holding the embedding vector. */
    public static final String DEFAULT_VECTOR_ATTRIBUTE = "embedding";

    /** Default name of the partition key attribute holding the embedding id. */
    public static final String DEFAULT_KEY_ATTRIBUTE = "id";

    /** Default name of the attribute holding the item expiry as a Unix epoch second, when TTL is on. */
    public static final String DEFAULT_TTL_ATTRIBUTE = "expiresAt";

    private static final Region DEFAULT_REGION = Region.US_EAST_1;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final int SECONDS_TO_WAIT_FOR_TABLE = 60;

    /** DynamoDB BatchWriteItem accepts at most 25 write requests per call. */
    private static final int MAX_BATCH_WRITE_SIZE = 25;

    /** Maximum number of BatchWriteItem calls per chunk before giving up on unprocessed items. */
    private static final int MAX_BATCH_WRITE_ATTEMPTS = 10;

    private static final long BATCH_WRITE_BASE_BACKOFF_MILLIS = 100;
    private static final long MAX_BACKOFF_MILLIS = 5_000;

    /** DynamoDB SearchVectors limits TopK to the range 1..100. */
    private static final int MAX_TOP_K = 100;

    /** 9999-12-31T23:59:59Z. Larger values are almost certainly epoch milliseconds, not seconds. */
    private static final long MAX_EPOCH_SECOND = 253_402_300_799L;

    private final DynamoDbClient dynamoDbClient;

    /** True only when this store created the client itself and is therefore responsible for closing it. */
    private final boolean ownsClient;

    private final Region region;
    private final AwsCredentialsProvider credentialsProvider;
    private final Duration timeout;

    /** Null when the caller did not supply an async client. */
    private final DynamoDbAsyncClient suppliedAsyncClient;

    /** Separate from the monitor used to initialize the table, which can be held while waiting for the table. */
    private final Lock asyncClientLock = new ReentrantLock();

    private DynamoDbAsyncClient ownedAsyncClient;
    private boolean closed;

    private final String tableName;
    private final String indexName;
    private final String keyAttribute;
    private final String vectorAttribute;
    private final String textMetadataKey;
    private final VectorDistanceFunction distanceFunction;
    private final boolean createTableIfNotExists;
    private final Map<String, ScalarAttributeType> inlineFilterAttributes;

    /** Null when TTL is off; otherwise the attribute holding each item's expiry. */
    private final String ttlAttribute;

    /** Null when items without their own expiry never expire. */
    private final Duration ttl;

    private final Clock clock;

    /** Set once the table (and its TTL, when on) has been verified or created by this store. */
    private volatile boolean tableReady;

    public DynamoDbEmbeddingStore(Builder builder) {
        this.tableName = ensureNotNull(builder.tableName, "tableName");
        this.indexName = ensureNotNull(builder.indexName, "indexName");
        this.keyAttribute = getOrDefault(builder.keyAttribute, DEFAULT_KEY_ATTRIBUTE);
        this.vectorAttribute = getOrDefault(builder.vectorAttribute, DEFAULT_VECTOR_ATTRIBUTE);
        this.textMetadataKey = getOrDefault(builder.textMetadataKey, DEFAULT_TEXT_METADATA_KEY);
        this.distanceFunction = getOrDefault(builder.distanceFunction, VectorDistanceFunction.COSINE);
        this.createTableIfNotExists = getOrDefault(builder.createTableIfNotExists, true);
        this.inlineFilterAttributes = resolveInlineFilterAttributes(builder);
        this.ttl = resolveTtl(builder);
        this.ttlAttribute = resolveTtlAttribute(builder);
        this.clock = getOrDefault(builder.clock, Clock.systemUTC());
        this.region = isNull(builder.region) ? DEFAULT_REGION : Region.of(builder.region);
        this.timeout = getOrDefault(builder.timeout, DEFAULT_TIMEOUT);
        this.ownsClient = isNull(builder.dynamoDbClient);
        this.credentialsProvider = ownsClient
                ? getOrDefault(builder.credentialsProvider, DefaultCredentialsProvider::create)
                : builder.credentialsProvider;
        this.dynamoDbClient = ownsClient ? createClient() : builder.dynamoDbClient;
        this.suppliedAsyncClient = builder.dynamoDbAsyncClient;
    }

    private Map<String, ScalarAttributeType> resolveInlineFilterAttributes(Builder builder) {
        Map<String, ScalarAttributeType> resolved = new LinkedHashMap<>();
        if (builder.inlineFilterAttributeTypes != null) {
            resolved.putAll(builder.inlineFilterAttributeTypes);
        }
        if (builder.inlineFilterAttributes != null) {
            for (String attribute : builder.inlineFilterAttributes) {
                resolved.putIfAbsent(attribute, ScalarAttributeType.S);
            }
        }
        for (Map.Entry<String, ScalarAttributeType> entry : resolved.entrySet()) {
            ScalarAttributeType type = entry.getValue();
            if (type != ScalarAttributeType.S && type != ScalarAttributeType.N) {
                throw new IllegalArgumentException("Inline filter attribute '" + entry.getKey() + "' has type " + type
                        + ", but DynamoDB vector search inline filters support only S (string) and N (number). "
                        + "Metadata is never stored as binary (B).");
            }
            String name = entry.getKey();
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Inline filter attribute names must not be blank.");
            }
            if (name.equals(keyAttribute)) {
                throw new IllegalArgumentException("Inline filter attribute '" + name
                        + "' collides with the partition key attribute; the key is already part of the search schema.");
            }
            if (name.equals(vectorAttribute) || name.equals(textMetadataKey)) {
                throw new IllegalArgumentException("Inline filter attribute '" + name
                        + "' collides with the vector or text attribute; choose a distinct name.");
            }
        }
        return Collections.unmodifiableMap(resolved);
    }

    private Duration resolveTtl(Builder builder) {
        if (builder.ttl == null) {
            return null;
        }
        ensureTrue(
                !builder.ttl.isZero() && !builder.ttl.isNegative(),
                "ttl must be a positive duration, but was " + builder.ttl);
        ensureTrue(
                builder.ttl.getSeconds() >= 1,
                "ttl must be at least one second (DynamoDB TTL has second granularity), but was " + builder.ttl);
        return builder.ttl;
    }

    private String resolveTtlAttribute(Builder builder) {
        if (builder.ttlAttribute == null && ttl == null) {
            return null;
        }
        String attribute = getOrDefault(builder.ttlAttribute, DEFAULT_TTL_ATTRIBUTE);
        if (attribute.isBlank()) {
            throw new IllegalArgumentException("ttlAttribute must not be blank");
        }
        if (attribute.equals(keyAttribute)
                || attribute.equals(vectorAttribute)
                || attribute.equals(textMetadataKey)
                || inlineFilterAttributes.containsKey(attribute)) {
            throw new IllegalArgumentException("ttlAttribute '" + attribute
                    + "' collides with the key, vector, text, or an inline filter attribute; choose a distinct name.");
        }
        return attribute;
    }

    private DynamoDbClient createClient() {
        return DynamoDbClient.builder()
                .region(region)
                .credentialsProvider(credentialsProvider)
                .overrideConfiguration(config -> config.apiCallTimeout(timeout))
                .build();
    }

    private DynamoDbAsyncClient asyncClient() {
        if (suppliedAsyncClient != null) {
            return suppliedAsyncClient;
        }
        if (!ownsClient) {
            throw new AsyncNotSupportedException("searchAsync() needs an async client when the store is built with a "
                    + "custom dynamoDbClient. Set dynamoDbAsyncClient on the DynamoDbEmbeddingStore builder.");
        }
        asyncClientLock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("DynamoDbEmbeddingStore is closed");
            }
            if (ownedAsyncClient == null) {
                ownedAsyncClient = DynamoDbAsyncClient.builder()
                        .region(region)
                        .credentialsProvider(credentialsProvider)
                        .overrideConfiguration(config -> config.apiCallTimeout(timeout))
                        .build();
            }
            return ownedAsyncClient;
        } finally {
            asyncClientLock.unlock();
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder for {@link DynamoDbEmbeddingStore}.
     *
     * <p>Example usage:
     * <pre>{@code
     * DynamoDbEmbeddingStore store = DynamoDbEmbeddingStore.builder()
     *     .tableName("my-embeddings")
     *     .indexName("my-vector-index")
     *     .region("us-east-1")
     *     .build();
     * }</pre>
     */
    public static class Builder {

        public Builder() {}

        private DynamoDbClient dynamoDbClient;
        private DynamoDbAsyncClient dynamoDbAsyncClient;
        private String tableName;
        private String indexName;
        private String keyAttribute;
        private String vectorAttribute;
        private String textMetadataKey;
        private String region;
        private AwsCredentialsProvider credentialsProvider;
        private Duration timeout;
        private VectorDistanceFunction distanceFunction;
        private Boolean createTableIfNotExists;
        private List<String> inlineFilterAttributes;
        private Map<String, ScalarAttributeType> inlineFilterAttributeTypes;
        private String ttlAttribute;
        private Duration ttl;
        private Clock clock;

        /**
         * Sets a pre-configured {@link DynamoDbClient}. If not set, one is created from the region,
         * credentials provider and timeout.
         */
        public Builder dynamoDbClient(DynamoDbClient dynamoDbClient) {
            this.dynamoDbClient = dynamoDbClient;
            return this;
        }

        /**
         * Sets a pre-configured {@link DynamoDbAsyncClient}, used only by
         * {@link DynamoDbEmbeddingStore#searchAsync(EmbeddingSearchRequest)}. If not set, one is created on the first
         * call from the region, credentials provider and timeout, unless {@link #dynamoDbClient(DynamoDbClient)} is
         * set: then {@code searchAsync} fails with {@link AsyncNotSupportedException}.
         */
        public Builder dynamoDbAsyncClient(DynamoDbAsyncClient dynamoDbAsyncClient) {
            this.dynamoDbAsyncClient = dynamoDbAsyncClient;
            return this;
        }

        /** Sets the DynamoDB table name. Required. */
        public Builder tableName(String tableName) {
            this.tableName = tableName;
            return this;
        }

        /** Sets the vector index name within the table. Required. */
        public Builder indexName(String indexName) {
            this.indexName = indexName;
            return this;
        }

        /** Sets the partition key attribute name. Defaults to {@value #DEFAULT_KEY_ATTRIBUTE}. */
        public Builder keyAttribute(String keyAttribute) {
            this.keyAttribute = keyAttribute;
            return this;
        }

        /** Sets the attribute name that holds the embedding vector. Defaults to {@value #DEFAULT_VECTOR_ATTRIBUTE}. */
        public Builder vectorAttribute(String vectorAttribute) {
            this.vectorAttribute = vectorAttribute;
            return this;
        }

        /** Sets the metadata key for the text content. Defaults to {@value #DEFAULT_TEXT_METADATA_KEY}. */
        public Builder textMetadataKey(String textMetadataKey) {
            this.textMetadataKey = textMetadataKey;
            return this;
        }

        /** Sets the AWS region. Defaults to us-east-1. */
        public Builder region(String region) {
            this.region = region;
            return this;
        }

        /** Sets the AWS credentials provider. Defaults to {@link DefaultCredentialsProvider}. */
        public Builder credentialsProvider(AwsCredentialsProvider credentialsProvider) {
            this.credentialsProvider = credentialsProvider;
            return this;
        }

        /** Sets the API call timeout. Defaults to 30 seconds. */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /** Sets the distance function for similarity search. Defaults to COSINE. */
        public Builder distanceFunction(VectorDistanceFunction distanceFunction) {
            this.distanceFunction = distanceFunction;
            return this;
        }

        /**
         * Sets whether the store manages the table: creating the table and vector index if they do not exist
         * and, when TTL is on, enabling DynamoDB TTL on the table. Defaults to true.
         */
        public Builder createTableIfNotExists(Boolean createTableIfNotExists) {
            this.createTableIfNotExists = createTableIfNotExists;
            return this;
        }

        /**
         * Declares the metadata attributes that can be used in filters, each typed as a DynamoDB
         * string ({@code S}). These become {@code INLINE_FILTER} elements of the vector index search
         * schema and can therefore only be set when the index is created. Defaults to none (no
         * metadata filtering).
         *
         * <p>Use {@link #inlineFilterAttributes(Map)} to declare numeric ({@code N}) filter
         * attributes such as {@code Integer} or {@code Long} metadata.
         */
        public Builder inlineFilterAttributes(List<String> inlineFilterAttributes) {
            this.inlineFilterAttributes = inlineFilterAttributes;
            return this;
        }

        /**
         * Declares the metadata attributes that can be used in filters, each with its DynamoDB scalar
         * type. Only {@link ScalarAttributeType#S} (strings, including {@code Float} and {@code Double}
         * metadata, which are stored as strings) and {@link ScalarAttributeType#N} (integer and long
         * metadata) are supported; {@link ScalarAttributeType#B} (binary) is rejected at {@link #build()},
         * since metadata is never stored as binary. These become {@code INLINE_FILTER} elements of
         * the vector index search schema and can therefore only be set when the index is created.
         */
        public Builder inlineFilterAttributes(Map<String, ScalarAttributeType> inlineFilterAttributeTypes) {
            this.inlineFilterAttributeTypes = inlineFilterAttributeTypes;
            return this;
        }

        /**
         * Turns TTL on using the given attribute to hold each item's expiry (a Unix epoch second). An item
         * expires when its segment carries an {@code Integer} or {@code Long} metadata entry under this name;
         * items without one expire only if {@link #ttl(Duration)} is set. Defaults to
         * {@value #DEFAULT_TTL_ATTRIBUTE} when only {@link #ttl(Duration)} is set.
         */
        public Builder ttlAttribute(String ttlAttribute) {
            this.ttlAttribute = ttlAttribute;
            return this;
        }

        /**
         * Turns TTL on and sets how long an item without its own expiry lives after it is written. Must be
         * positive. Not set by default, in which case only items carrying an expiry under
         * {@link #ttlAttribute(String)} expire.
         */
        public Builder ttl(Duration ttl) {
            this.ttl = ttl;
            return this;
        }

        Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        public DynamoDbEmbeddingStore build() {
            return new DynamoDbEmbeddingStore(this);
        }
    }

    @Override
    public String add(Embedding embedding) {
        String id = randomUUID();
        add(id, embedding);
        return id;
    }

    @Override
    public void add(String id, Embedding embedding) {
        addInternal(id, embedding, null);
    }

    @Override
    public String add(Embedding embedding, TextSegment textSegment) {
        String id = randomUUID();
        addInternal(id, embedding, textSegment);
        return id;
    }

    @Override
    public List<String> addAll(List<Embedding> embeddings) {
        List<String> ids = embeddings.stream().map(ignored -> randomUUID()).collect(toList());
        addAll(ids, embeddings, null);
        return ids;
    }

    @Override
    public List<String> addAll(List<Embedding> embeddings, List<TextSegment> textSegments) {
        List<String> ids = embeddings.stream().map(ignored -> randomUUID()).collect(toList());
        addAll(ids, embeddings, textSegments);
        return ids;
    }

    @Override
    public void addAll(List<String> ids, List<Embedding> embeddings, List<TextSegment> textSegments) {
        ensureNotEmpty(ids, "ids");
        ensureNotEmpty(embeddings, "embeddings");
        ensureTrue(ids.size() == embeddings.size(), "ids and embeddings must have the same size");
        ensureTrue(
                textSegments == null || textSegments.size() == embeddings.size(),
                "textSegments and embeddings must have the same size");

        if (!tableReady) {
            ensureInitialized(embeddings.get(0).dimension());
        }

        List<WriteRequest> writeRequests = new ArrayList<>(embeddings.size());
        for (int i = 0; i < embeddings.size(); i++) {
            String id = ids.get(i);
            Embedding embedding = embeddings.get(i);
            TextSegment textSegment = textSegments != null ? textSegments.get(i) : null;

            Map<String, AttributeValue> item = buildItem(id, embedding, textSegment);
            writeRequests.add(WriteRequest.builder()
                    .putRequest(PutRequest.builder().item(item).build())
                    .build());
        }

        batchWrite(writeRequests);
    }

    private void addInternal(String id, Embedding embedding, TextSegment textSegment) {
        addAll(
                Collections.singletonList(id),
                Collections.singletonList(embedding),
                textSegment == null ? null : Collections.singletonList(textSegment));
    }

    private void batchWrite(List<WriteRequest> writeRequests) {
        for (int start = 0; start < writeRequests.size(); start += MAX_BATCH_WRITE_SIZE) {
            int end = Math.min(start + MAX_BATCH_WRITE_SIZE, writeRequests.size());
            List<WriteRequest> chunk = writeRequests.subList(start, end);

            Map<String, List<WriteRequest>> requestItems = new HashMap<>();
            requestItems.put(tableName, new ArrayList<>(chunk));

            // BatchWriteItem may return unprocessed items under load; retry them with exponential
            // backoff, giving up after MAX_BATCH_WRITE_ATTEMPTS so persistent throttling cannot spin
            // forever.
            Map<String, List<WriteRequest>> unprocessed = requestItems;
            for (int attempt = 1; !unprocessed.isEmpty(); attempt++) {
                BatchWriteItemRequest request = BatchWriteItemRequest.builder()
                        .requestItems(unprocessed)
                        .build();
                unprocessed = dynamoDbClient.batchWriteItem(request).unprocessedItems();
                if (unprocessed.isEmpty()) {
                    break;
                }
                if (attempt >= MAX_BATCH_WRITE_ATTEMPTS) {
                    throw new IllegalStateException("DynamoDB BatchWriteItem still had unprocessed items after "
                            + MAX_BATCH_WRITE_ATTEMPTS + " attempts; giving up (likely sustained throttling)");
                }
                sleep(backoffMillis(attempt));
            }
        }
    }

    /** Exponential backoff (100ms, 200ms, 400ms, ...) capped at 5 seconds. */
    private static long backoffMillis(int attempt) {
        return Math.min(BATCH_WRITE_BASE_BACKOFF_MILLIS << (attempt - 1), MAX_BACKOFF_MILLIS);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while backing off before a BatchWriteItem retry", e);
        }
    }

    @Override
    public EmbeddingSearchResult<TextSegment> search(EmbeddingSearchRequest request) {
        SearchVectorsResponse response;
        try {
            response = dynamoDbClient.searchVectors(toSearchVectorsRequest(request));
        } catch (ResourceNotFoundException e) {
            // Table or index does not exist yet (created lazily on first add)
            return new EmbeddingSearchResult<>(Collections.emptyList());
        }
        return toSearchResult(response, request);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Backed by {@link DynamoDbAsyncClient#searchVectors(SearchVectorsRequest)}, so no thread is blocked while the
     * search is running. Cancelling the returned future aborts the request.
     */
    @Experimental
    @Override
    public CompletableFuture<EmbeddingSearchResult<TextSegment>> searchAsync(EmbeddingSearchRequest request) {
        return failOnThrow(() -> {
            CompletableFuture<SearchVectorsResponse> search =
                    asyncClient().searchVectors(toSearchVectorsRequest(request));
            CompletableFuture<EmbeddingSearchResult<TextSegment>> result = search.handle((response, error) -> {
                if (error == null) {
                    return toSearchResult(response, request);
                }
                Throwable cause = unwrapCompletionException(error);
                if (cause instanceof ResourceNotFoundException) {
                    return new EmbeddingSearchResult<>(Collections.emptyList());
                }
                throw new CompletionException(cause);
            });
            propagateCancellation(result, search);
            return result;
        });
    }

    private SearchVectorsRequest toSearchVectorsRequest(EmbeddingSearchRequest request) {
        if (request.maxResults() > MAX_TOP_K) {
            log.warn(
                    "DynamoDB vector search limits maxResults to {}. Requested: {}. Results will be capped.",
                    MAX_TOP_K,
                    request.maxResults());
        }
        int topK = Math.max(1, Math.min(request.maxResults(), MAX_TOP_K));

        SearchVectorsRequest.Builder queryBuilder = SearchVectorsRequest.builder()
                .tableName(tableName)
                .indexName(indexName)
                .topK(topK)
                .searchVector(toAttributeValues(request.queryEmbedding().vector()));

        if (request.filter() != null) {
            DynamoDbMetadataFilterMapper.SearchCondition condition = DynamoDbMetadataFilterMapper.map(request.filter());
            queryBuilder
                    .searchConditionExpression(condition.expression)
                    .expressionAttributeNames(condition.expressionAttributeNames)
                    .expressionAttributeValues(condition.expressionAttributeValues);
        }

        return queryBuilder.build();
    }

    private EmbeddingSearchResult<TextSegment> toSearchResult(
            SearchVectorsResponse response, EmbeddingSearchRequest request) {
        long now = clock.instant().getEpochSecond();
        int expired = 0;
        List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>();
        for (SearchResultItem result : response.searchResults()) {
            double score = distanceToScore(result.score());
            if (score < request.minScore()) {
                continue;
            }

            Map<String, AttributeValue> item = result.item();
            if (isExpired(item, now)) {
                expired++;
                continue;
            }

            String id = item.containsKey(keyAttribute) ? item.get(keyAttribute).s() : null;
            if (id == null) {
                // The key was not projected into the result: likely a misconfigured keyAttribute or
                // index projection. Surface it rather than silently returning a null-id match.
                log.warn(
                        "DynamoDB search result is missing the key attribute '{}'; returning a match with a null id. "
                                + "Check that keyAttribute matches the table's partition key.",
                        keyAttribute);
            }
            TextSegment textSegment = extractTextSegment(item);

            matches.add(new EmbeddingMatch<>(score, id, null, textSegment));
        }

        if (expired > 0) {
            log.debug("Dropped {} expired matches from the search on table {}", expired, tableName);
        }

        return new EmbeddingSearchResult<>(matches);
    }

    private boolean isExpired(Map<String, AttributeValue> item, long now) {
        if (ttlAttribute == null || item == null) {
            return false;
        }
        AttributeValue expiresAt = item.get(ttlAttribute);
        if (expiresAt == null || expiresAt.n() == null) {
            return false;
        }
        // DynamoDB deletes an item once its expiry is strictly in the past; match that boundary here.
        return new BigDecimal(expiresAt.n()).longValue() < now;
    }

    @Override
    public void removeAll(Collection<String> ids) {
        if (isNullOrEmpty(ids)) {
            return;
        }

        List<WriteRequest> writeRequests = new ArrayList<>(ids.size());
        for (String id : ids) {
            Map<String, AttributeValue> key = Map.of(keyAttribute, AttributeValue.fromS(id));
            writeRequests.add(WriteRequest.builder()
                    .deleteRequest(DeleteRequest.builder().key(key).build())
                    .build());
        }

        try {
            batchWrite(writeRequests);
        } catch (ResourceNotFoundException e) {
            // Table does not exist yet - nothing to delete
        }
    }

    @Override
    public void removeAll(Filter filter) {
        throw new UnsupportedOperationException("removeAll(Filter) is not supported by DynamoDB vector search");
    }

    @Override
    public void removeAll() {
        List<Map<String, AttributeValue>> keys = scanAllKeys();
        if (keys.isEmpty()) {
            return;
        }

        List<WriteRequest> writeRequests = new ArrayList<>(keys.size());
        for (Map<String, AttributeValue> key : keys) {
            writeRequests.add(WriteRequest.builder()
                    .deleteRequest(DeleteRequest.builder().key(key).build())
                    .build());
        }
        batchWrite(writeRequests);
    }

    private List<Map<String, AttributeValue>> scanAllKeys() {
        List<Map<String, AttributeValue>> keys = new ArrayList<>();
        Map<String, AttributeValue> lastEvaluatedKey = null;
        try {
            do {
                var scanBuilder = software.amazon.awssdk.services.dynamodb.model.ScanRequest.builder()
                        .tableName(tableName)
                        .projectionExpression("#k")
                        .expressionAttributeNames(Map.of("#k", keyAttribute));
                if (lastEvaluatedKey != null && !lastEvaluatedKey.isEmpty()) {
                    scanBuilder.exclusiveStartKey(lastEvaluatedKey);
                }
                var scanResponse = dynamoDbClient.scan(scanBuilder.build());
                for (Map<String, AttributeValue> item : scanResponse.items()) {
                    keys.add(Map.of(keyAttribute, item.get(keyAttribute)));
                }
                lastEvaluatedKey = scanResponse.lastEvaluatedKey();
            } while (lastEvaluatedKey != null && !lastEvaluatedKey.isEmpty());
        } catch (ResourceNotFoundException e) {
            return Collections.emptyList();
        }
        return keys;
    }

    private synchronized void ensureInitialized(int dimension) {
        if (tableReady) {
            return;
        }
        if (createTableIfNotExists) {
            try {
                if (!tableExists()) {
                    createTable(dimension);
                }
                if (ttlAttribute != null) {
                    ensureTimeToLive();
                }
            } catch (RuntimeException e) {
                log.warn(
                        "Failed to initialize table {} (create table and/or enable TTL); will retry on the next write. "
                                + "Check the table configuration and that the credentials allow DescribeTable, "
                                + "CreateTable and UpdateTimeToLive.",
                        tableName,
                        e);
                throw e;
            }
        } else if (ttlAttribute != null) {
            warnIfTimeToLiveNotEnabled();
        }
        tableReady = true;
    }

    /**
     * When the store does not manage the table but TTL is configured, DynamoDB TTL must be enabled out of band.
     * Probe it once and warn if it is missing, since items would otherwise be stamped with expiries that DynamoDB
     * never acts on. Read-only and best-effort: a failure to describe must not block writes.
     */
    private void warnIfTimeToLiveNotEnabled() {
        try {
            TimeToLiveDescription current = describeTimeToLive();
            if (!isTimeToLiveOn(current) || !ttlAttribute.equals(current.attributeName())) {
                log.warn(
                        "The store stamps expiries under attribute '{}' on table {}, but DynamoDB TTL is not enabled "
                                + "on that attribute (createTableIfNotExists is false, so the store does not enable it). "
                                + "Expired items will be hidden from search but never deleted; enable TTL on the table.",
                        ttlAttribute,
                        tableName);
            }
        } catch (RuntimeException e) {
            log.warn("Could not verify DynamoDB TTL configuration on table {}", tableName, e);
        }
    }

    private boolean tableExists() {
        try {
            dynamoDbClient.describeTable(
                    DescribeTableRequest.builder().tableName(tableName).build());
            return true;
        } catch (ResourceNotFoundException e) {
            return false;
        }
    }

    private void createTable(int dimension) {
        List<SearchSchemaElement> searchSchema = new ArrayList<>();
        List<AttributeDefinition> attributeDefinitions = new ArrayList<>();
        attributeDefinitions.add(AttributeDefinition.builder()
                .attributeName(keyAttribute)
                .attributeType(ScalarAttributeType.S)
                .build());
        for (Map.Entry<String, ScalarAttributeType> entry : inlineFilterAttributes.entrySet()) {
            searchSchema.add(SearchSchemaElement.builder()
                    .attributeName(entry.getKey())
                    .searchSchemaElementType(SearchSchemaElementType.INLINE_FILTER)
                    .build());
            attributeDefinitions.add(AttributeDefinition.builder()
                    .attributeName(entry.getKey())
                    .attributeType(entry.getValue())
                    .build());
        }

        VectorIndex.Builder vectorIndexBuilder = VectorIndex.builder()
                .indexName(indexName)
                .vectorAttribute(VectorAttributeDefinition.builder()
                        .attributeName(vectorAttribute)
                        .build())
                .dimensions((long) dimension)
                .distanceFunction(distanceFunction)
                .projection(
                        Projection.builder().projectionType(ProjectionType.ALL).build());
        if (!searchSchema.isEmpty()) {
            vectorIndexBuilder.searchSchema(searchSchema);
        }

        CreateTableRequest request = CreateTableRequest.builder()
                .tableName(tableName)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attributeDefinitions)
                .keySchema(KeySchemaElement.builder()
                        .attributeName(keyAttribute)
                        .keyType(KeyType.HASH)
                        .build())
                .vectorIndexes(vectorIndexBuilder.build())
                .build();

        dynamoDbClient.createTable(request);
        waitForTableActive();
    }

    private void ensureTimeToLive() {
        TimeToLiveDescription current = describeTimeToLive();
        if (isTimeToLiveOn(current)) {
            ensureSameTimeToLiveAttribute(current);
            return;
        }
        try {
            dynamoDbClient.updateTimeToLive(UpdateTimeToLiveRequest.builder()
                    .tableName(tableName)
                    .timeToLiveSpecification(TimeToLiveSpecification.builder()
                            .enabled(true)
                            .attributeName(ttlAttribute)
                            .build())
                    .build());
            log.info("Enabled DynamoDB TTL on attribute '{}' of table {}", ttlAttribute, tableName);
        } catch (DynamoDbException e) {
            // UpdateTimeToLive failed. Re-probe to distinguish a genuine failure from a concurrent enable, but do
            // not let the probe itself mask the original cause.
            TimeToLiveDescription after;
            try {
                after = describeTimeToLive();
            } catch (RuntimeException probeFailure) {
                e.addSuppressed(probeFailure);
                throw e;
            }
            if (!isTimeToLiveOn(after)) {
                throw e;
            }
            ensureSameTimeToLiveAttribute(after);
            log.debug("DynamoDB TTL on table {} was enabled concurrently", tableName);
        }
    }

    private TimeToLiveDescription describeTimeToLive() {
        return dynamoDbClient
                .describeTimeToLive(
                        DescribeTimeToLiveRequest.builder().tableName(tableName).build())
                .timeToLiveDescription();
    }

    private static boolean isTimeToLiveOn(TimeToLiveDescription description) {
        TimeToLiveStatus status = description.timeToLiveStatus();
        return status == TimeToLiveStatus.ENABLED || status == TimeToLiveStatus.ENABLING;
    }

    private void ensureSameTimeToLiveAttribute(TimeToLiveDescription description) {
        if (description.attributeName() != null && !ttlAttribute.equals(description.attributeName())) {
            throw new IllegalStateException("DynamoDB TTL on table " + tableName + " is enabled on attribute '"
                    + description.attributeName() + "', but the store is configured with ttlAttribute '"
                    + ttlAttribute + "'. A table has a single TTL attribute; configure the store with '"
                    + description.attributeName() + "' or change the table's TTL.");
        }
    }

    private void waitForTableActive() {
        long startTime = System.nanoTime();
        long timeoutNanos = TimeUnit.SECONDS.toNanos(SECONDS_TO_WAIT_FOR_TABLE);

        while (System.nanoTime() - startTime < timeoutNanos) {
            try {
                DescribeTableResponse response = dynamoDbClient.describeTable(
                        DescribeTableRequest.builder().tableName(tableName).build());
                if (response.table().tableStatus() == TableStatus.ACTIVE) {
                    return;
                }
            } catch (ResourceNotFoundException e) {
                // table not visible yet
            }
            sleep(1000);
        }
        throw new IllegalStateException("DynamoDB table " + tableName + " and its vector index were not ACTIVE within "
                + SECONDS_TO_WAIT_FOR_TABLE + " seconds");
    }

    private Map<String, AttributeValue> buildItem(String id, Embedding embedding, TextSegment textSegment) {
        Map<String, AttributeValue> item = new LinkedHashMap<>();
        item.put(keyAttribute, AttributeValue.fromS(id));
        item.put(vectorAttribute, AttributeValue.fromL(toAttributeValues(embedding.vector())));

        Long expiresAt = null;
        if (textSegment != null) {
            item.put(textMetadataKey, AttributeValue.fromS(textSegment.text()));
            if (textSegment.metadata() != null) {
                for (Map.Entry<String, Object> entry :
                        textSegment.metadata().toMap().entrySet()) {
                    String key = entry.getKey();
                    Object value = entry.getValue();
                    if (value == null) {
                        continue;
                    }
                    if (key.equals(ttlAttribute)) {
                        expiresAt = toEpochSecond(key, value);
                        continue;
                    }
                    if (key.equals(keyAttribute) || key.equals(vectorAttribute) || key.equals(textMetadataKey)) {
                        throw new IllegalArgumentException("Metadata key '" + key
                                + "' collides with a reserved DynamoDB attribute (id / vector / text). "
                                + "Rename the metadata key, or configure a different keyAttribute, "
                                + "vectorAttribute or textMetadataKey on the store.");
                    }
                    AttributeValue encoded = DynamoDbAttributeCodec.encode(value);
                    ensureInlineFilterTypeMatches(key, encoded);
                    item.put(key, encoded);
                }
            }
        }

        if (expiresAt == null && ttl != null) {
            expiresAt = clock.instant().plus(ttl).getEpochSecond();
            if (expiresAt > MAX_EPOCH_SECOND) {
                throw new IllegalArgumentException("ttl " + ttl + " puts the item's expiry beyond the maximum Unix "
                        + "epoch second " + MAX_EPOCH_SECOND + "; use a shorter ttl");
            }
        }
        if (expiresAt != null) {
            item.put(ttlAttribute, AttributeValue.fromN(Long.toString(expiresAt)));
        }

        return item;
    }

    private static long toEpochSecond(String key, Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            throw new IllegalArgumentException("Metadata key '" + key + "' is the TTL attribute and must be an "
                    + "Integer or Long Unix epoch second, but was "
                    + value.getClass().getSimpleName());
        }
        long epochSecond = ((Number) value).longValue();
        if (epochSecond <= 0 || epochSecond > MAX_EPOCH_SECOND) {
            throw new IllegalArgumentException("Metadata key '" + key + "' is the TTL attribute and must be a Unix "
                    + "epoch second between 1 and " + MAX_EPOCH_SECOND + ", but was " + epochSecond
                    + " (epoch milliseconds are not supported)");
        }
        return epochSecond;
    }

    private void ensureInlineFilterTypeMatches(String key, AttributeValue encoded) {
        ScalarAttributeType declaredType = inlineFilterAttributes.get(key);
        if (declaredType == null) {
            return;
        }
        ScalarAttributeType actualType;
        if (encoded.n() != null) {
            actualType = ScalarAttributeType.N;
        } else if (encoded.s() != null) {
            actualType = ScalarAttributeType.S;
        } else {
            throw new IllegalArgumentException("Metadata key '" + key
                    + "' holds a Boolean (BOOL) value, which cannot be an inline filter attribute; "
                    + "store the flag as a String or an Integer instead");
        }
        if (declaredType != actualType) {
            throw new IllegalArgumentException("Metadata key '" + key + "' is declared as inline filter type "
                    + declaredType + ", but its value encodes to DynamoDB type " + actualType
                    + ". Numeric filters require Integer/Long metadata (N); string, float and double "
                    + "metadata are stored as S.");
        }
    }

    private TextSegment extractTextSegment(Map<String, AttributeValue> item) {
        if (item == null || item.isEmpty() || !item.containsKey(textMetadataKey)) {
            return null;
        }

        String text = item.get(textMetadataKey).s();
        if (text == null) {
            return null;
        }

        Map<String, Object> extractedMetadata = new HashMap<>();
        for (Map.Entry<String, AttributeValue> entry : item.entrySet()) {
            String key = entry.getKey();
            if (key.equals(keyAttribute) || key.equals(vectorAttribute) || key.equals(textMetadataKey)) {
                continue;
            }
            Object value = DynamoDbAttributeCodec.decode(entry.getValue());
            if (value != null) {
                extractedMetadata.put(key, value);
            }
        }

        return TextSegment.from(text, extractedMetadata.isEmpty() ? new Metadata() : new Metadata(extractedMetadata));
    }

    // Manual loop avoids boxing overhead from streams
    private List<AttributeValue> toAttributeValues(float[] array) {
        List<AttributeValue> list = new ArrayList<>(array.length);
        for (float f : array) {
            list.add(AttributeValue.fromN(Float.toString(f)));
        }
        return list;
    }

    private double distanceToScore(Double score) {
        if (score == null) {
            return 0.0;
        }
        switch (distanceFunction) {
            case COSINE:
                // DynamoDB cosine score ranges from 0 (identical) to 2 (opposite): score = 1 - cosineSimilarity.
                return RelevanceScore.fromCosineSimilarity(1.0 - score);
            case DOT_PRODUCT:
                // Higher is better; map into (0, 1] with a monotonic squashing function.
                return 1.0 / (1.0 + Math.exp(-score));
            case EUCLIDEAN:
            default:
                // Lower distance is better.
                return 1.0 / (1.0 + score);
        }
    }

    /**
     * Closes the underlying {@link DynamoDbClient} and {@link DynamoDbAsyncClient}, but only if this store created
     * them. Clients supplied via {@link Builder#dynamoDbClient(DynamoDbClient)} and
     * {@link Builder#dynamoDbAsyncClient(DynamoDbAsyncClient)} are owned by the caller and left open.
     */
    @Override
    public void close() {
        try {
            closeOwnedAsyncClient();
        } finally {
            if (ownsClient && dynamoDbClient != null) {
                dynamoDbClient.close();
            }
        }
    }

    private void closeOwnedAsyncClient() {
        asyncClientLock.lock();
        try {
            closed = true;
            if (ownedAsyncClient != null) {
                ownedAsyncClient.close();
            }
        } finally {
            asyncClientLock.unlock();
        }
    }
}
