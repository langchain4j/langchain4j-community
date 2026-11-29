# Reckoning Embedded

This module is intentionally separate from the Java 17 HTTP integration. It
uses Reckoning's embedded Java 25 runtime and is not required when the model
server is deployed separately.

The embedded ITs require the exact model caches and do not download weights.
The `0.0.17` runtime uses `sentence-transformers/all-MiniLM-L6-v2-JQ4` for
the embedding contract test; `embeddinggemma-2` requires a newer Reckoning
runtime than `0.0.17`.

Run the self-contained contract ITs with:

```bash
RECKONING_IT=true MAVEN_OPTS="-XX:TieredStopAtLevel=1" mvn \
  -pl models/langchain4j-community-reckoning-embedded \
  -Dit.test=ReckoningEmbeddedChatModelIT,ReckoningEmbeddedEmbeddingModelIT \
  -DskipITs=false verify
```

The tests use `ModelFetcher.withDownload(false)` and fail if the required
cache is missing. They are disabled unless `RECKONING_IT=true` is set.
