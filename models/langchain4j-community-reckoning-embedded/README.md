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

To build matching Reckoning `v0.0.17` native code without running tests, from
the community repository root run:

```bash
sh scripts/reckoning-native-it.sh
```

The script reuses `/tmp/reckoning-native-0.0.17` and copies libraries into
`target/reckoning-native/v0.0.17/<platform>`. Set `RECKONING_SOURCE` if the
Reckoning checkout is not the adjacent `../del2` directory. It also installs
the matching native classifier JAR locally because Reckoning `0.0.17` loads
native code from bundled JAR resources, not directly from `java.library.path`.
