# Reckoning Embedded

This module is intentionally separate from the Java 17 HTTP integration. It
uses Reckoning's embedded Java 25 runtime and is not required when the model
server is deployed separately.

The embedded ITs require the exact model caches and do not download weights.
The `0.0.18` runtime uses `sentence-transformers/all-MiniLM-L6-v2-JQ4` for
the embedding contract test. The embedded ITs require matching model caches.

Run the self-contained contract ITs with:

```bash
MAVEN_OPTS="-XX:TieredStopAtLevel=1" mvn \
  -pl models/langchain4j-community-reckoning-embedded \
  -Dreckoning.it=true \
  -Dit.test=ReckoningEmbeddedChatModelIT,ReckoningEmbeddedEmbeddingModelIT \
  -DskipITs=false verify
```

The tests use `ModelFetcher.withDownload(false)` and fail if the required
cache is missing. They are disabled unless `-Dreckoning.it=true` is set.

Run the focused Qwen 4B tool-call test with:

```bash
MAVEN_OPTS="-XX:TieredStopAtLevel=1" mvn \
  -pl models/langchain4j-community-reckoning-embedded \
  -Dreckoning.it=true \
  -Dit.test=ReckoningEmbeddedQwen4BToolsIT \
  -DskipITs=false verify
```

To build matching Reckoning `v0.0.18` native code without running tests, from
the community repository root run:

```bash
sh scripts/reckoning-native-it.sh
```

The script reuses `target/reckoning-native-0.0.18` and installs the locally built
`native-all:0.0.18` JAR. Set `RECKONING_SOURCE` if the Reckoning checkout is
not the adjacent `../del2` directory. The runtime discovers native code from
the bundled JAR resources, not directly from `java.library.path`.
