# Reckoning

This module connects LangChain4j to a running Reckoning inference server over
its HTTP API. It targets Java 17 and uses the published
`io.teknek.reckoning:client:0.0.18` client models.

```xml
<dependency>
    <groupId>dev.langchain4j</groupId>
    <artifactId>langchain4j-community-reckoning</artifactId>
    <version>${langchain4j.community.version}</version>
</dependency>
```

The HTTP integration provides `ReckoningChatModel` and
`ReckoningEmbeddingModel`. The separate `langchain4j-community-reckoning-embedded`
module is for applications that explicitly choose the Java 25 embedded runtime.

Real-model contract ITs are in the separate embedded module so they load the
cached models directly and do not require an external server.
