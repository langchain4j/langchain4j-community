# LangChain4j Community

[![Build Status](https://img.shields.io/github/actions/workflow/status/langchain4j/langchain4j-community/main.yaml?branch=main&style=for-the-badge&label=CI%20BUILD&logo=github)](https://github.com/langchain4j/langchain4j-community/actions/workflows/main.yaml)
[![Discord](https://img.shields.io/discord/1156626270772269217?logo=discord&style=for-the-badge)](https://discord.gg/JzTFvyjG6R)
[![Maven Version](https://img.shields.io/maven-central/v/dev.langchain4j/langchain4j-community-bom?logo=apachemaven&style=for-the-badge)](https://central.sonatype.com/artifact/dev.langchain4j/langchain4j-community-bom)
[![License](https://img.shields.io/github/license/langchain4j/langchain4j-community?style=for-the-badge)](https://github.com/langchain4j/langchain4j-community/blob/main/LICENSE)

Community-maintained integrations for [LangChain4j](https://github.com/langchain4j/langchain4j), the Java library for
building applications and agents with large language models (LLMs).

This repository contains model providers, embedding stores, chat memory stores, content retrievers, web search engines,
document loaders, parsers and transformers, code and browser execution engines, tools, an MCP server, and Spring Boot
starters. Each module implements the standard LangChain4j interfaces (`ChatModel`, `EmbeddingModel`, `EmbeddingStore`,
`ChatMemoryStore`, `ContentRetriever`, `WebSearchEngine`, ...). You use a community integration the same way as one
from the main repository, and you can replace one with another without changing the rest of your code.

The [Integrations](https://docs.langchain4j.dev/category/integrations) section of the documentation lists the
community integrations together with the ones from the main repository.

## Which version to use

Community versions follow LangChain4j versions. For example, community `1.24.0-beta34` is built against
LangChain4j `1.24.0`. Use the newest community release whose first two numbers match your LangChain4j version:
with LangChain4j `1.24.1`, for example, use the newest community `1.24.x` release.
The Maven Central badge at the top of this page shows the newest community release, and
[Maven Central](https://central.sonatype.com/artifact/dev.langchain4j/langchain4j-community-bom) lists all of them.

All community modules need Java 17 or newer. The ArcadeDB module needs Java 21 or newer.

Community versions end with `-beta` and a number: APIs are generally stable, but breaking changes can happen
between releases. Pin your dependency versions and read the
[release notes](https://github.com/langchain4j/langchain4j-community/releases) when you upgrade.

## Documentation

- [LangChain4j documentation](https://docs.langchain4j.dev) — the official docs; community integrations appear
  alongside core ones under [Integrations](https://docs.langchain4j.dev/category/integrations).
- [Javadoc](https://docs.langchain4j.dev/apidocs/index.html)
- Module guides in this repository:
  - [Spring Boot 3 STDIO MCP server](spring-boot-starters/langchain4j-community-mcp-server-spring-boot-starter/README.md)
  - [Spring Boot 4 STDIO MCP server](spring-boot4-starters/langchain4j-community-mcp-server-spring-boot4-starter/README.md)
  - [Prompt repetition (non-RAG + RAG)](langchain4j-community-prompt-repetition/README.md)
  - [SQL chat memory store](chat-memory-stores/langchain4j-community-sql/README.md)
  - [MongoDB chat memory store](chat-memory-stores/langchain4j-community-mongodb/README.md)
   - [Lucene content retriever](content-retrievers/langchain4j-community-lucene/README.md)
   - [Reckoning model integration](models/langchain4j-community-reckoning/README.md)
   - [Reckoning embedded integration](models/langchain4j-community-reckoning-embedded/README.md)
  - [Exa document loader](document-loaders/langchain4j-community-document-loader-exa/README.md)

## Getting Started

Pick an integration from the [documentation](https://docs.langchain4j.dev/category/integrations).
Import `langchain4j-community-bom`, so that all community modules you use have the same version:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>dev.langchain4j</groupId>
            <artifactId>langchain4j-community-bom</artifactId>
            <version>${langchain4j-community.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

Set the `langchain4j-community.version` property in your `pom.xml` to the version described in
[Which version to use](#which-version-to-use). Then add the modules you need, without a version.
Below is a quick start with [DashScope (Qwen)](https://docs.langchain4j.dev/integrations/language-models/dashscope)
as an example — every other module works the same way.

### Plain Java

```xml
<dependency>
    <groupId>dev.langchain4j</groupId>
    <artifactId>langchain4j-community-dashscope</artifactId>
</dependency>
```

### Reckoning

[Reckoning](https://github.com/edwardcapriolo/reckoning) is a Java inference
engine that can be used either through its HTTP server or directly in an
embedded Java 25 process. The Java 17 HTTP integration exposes LangChain4j's
`ChatModel` and request-based `EmbeddingModel` APIs.

```xml
<dependency>
    <groupId>dev.langchain4j</groupId>
    <artifactId>langchain4j-community-reckoning</artifactId>
    <version>${langchain4j.community.version}</version>
</dependency>
```

```java
import dev.langchain4j.community.model.dashscope.QwenChatModel;
import dev.langchain4j.model.chat.ChatModel;

ChatModel model = QwenChatModel.builder()
        .apiKey(System.getenv("DASHSCOPE_API_KEY"))
        .modelName("qwen-plus")
        .build();

String answer = model.chat("Hello from LangChain4j Community!");
System.out.println(answer);
```

### Spring Boot

Use the matching Spring Boot starter (see [spring-boot-starters](spring-boot-starters) for Spring Boot 3.x
and [spring-boot4-starters](spring-boot4-starters) for Spring Boot 4.x):

```xml
<dependency>
    <groupId>dev.langchain4j</groupId>
    <artifactId>langchain4j-community-dashscope-spring-boot-starter</artifactId>
</dependency>
```

```properties
langchain4j.community.dashscope.chat-model.api-key=${DASHSCOPE_API_KEY}
langchain4j.community.dashscope.chat-model.model-name=qwen-plus
```

The starter auto-configures `ChatModel`, `StreamingChatModel`, `EmbeddingModel`, and other beans,
which you can then inject wherever needed.

## Code Examples

- [langchain4j-examples](https://github.com/langchain4j/langchain4j-examples) — the official examples repository,
  which also covers several community integrations.
- Every module ships integration tests under `src/test` that double as runnable usage examples,
  e.g. [DashScope tests](models/langchain4j-community-dashscope/src/test).

## Get Help

Please use [Discord](https://discord.gg/JzTFvyjG6R) or [Stack Overflow](https://stackoverflow.com/search?q=langchain4j-community) to get help.

## Request Features

Please let us know what features you need by [opening an issue](https://github.com/langchain4j/langchain4j-community/issues/new/choose).

## Contribute

Contribution guidelines can be found [here](https://github.com/langchain4j/langchain4j-community/blob/main/CONTRIBUTING.md).

We welcome contributions of all kinds: new integrations, bug fixes, documentation, and examples.
A good way to start is to look at the open issues labeled
[P1](https://github.com/langchain4j/langchain4j-community/issues?q=is%3Aissue+is%3Aopen+label%3AP1) and
[P2](https://github.com/langchain4j/langchain4j-community/issues?q=is%3Aissue+is%3Aopen+label%3AP2).

Before submitting a PR, run `make lint` and `make format` locally.

## License

This project is licensed under the [Apache License 2.0](https://github.com/langchain4j/langchain4j-community/blob/main/LICENSE).
