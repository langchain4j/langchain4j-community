# Spring Boot 4 MCP server

This opt-in starter exposes explicitly selected Spring beans using the existing
`langchain4j-community-mcp-server`, over STDIO (`StdioMcpServerTransport`, the default)
or stateless Streamable HTTP (`JdkHttpMcpServerTransport`). It requires Java 17
or later and Spring Boot 4. There are no Spring AI dependencies.

Add `dev.langchain4j:langchain4j-community-mcp-server-spring-boot4-starter`, with its
version managed by the LangChain4j Community BOM. The `boot4` suffix follows the
repository convention: unsuffixed starters target Boot 3. For Boot 3 applications,
use the [Boot 3 variant](../../spring-boot-starters/langchain4j-community-mcp-server-spring-boot-starter/README.md).
Use only the starter matching your application's Spring Boot major version;
do not include both variants. Both use the same configuration properties and
tool-selection and lifecycle behavior.

## Configuration

```properties
spring.main.web-application-type=none
spring.main.banner-mode=off
logging.config=classpath:logback-mcp.xml
langchain4j.community.mcp.server.enabled=true
langchain4j.community.mcp.server.tool-bean-names=calculator
```

```java
@Configuration(proxyBeanMethods = false)
class ToolConfiguration {
    @Bean
    Calculator calculator() {
        return new Calculator();
    }

    static class Calculator {
        @Tool("Add two integers")
        public int add(int a, int b) {
            return a + b;
        }
    }
}
```

The imports above are `org.springframework.context.annotation.Bean`,
`org.springframework.context.annotation.Configuration`, and
`dev.langchain4j.agent.tool.Tool`.

**Stdout is exclusively for MCP JSON-RPC.** Disable the banner and direct all
console logging to stderr before starting the application. With Boot's default
Logback dependency, place the following `logback-mcp.xml` in `src/main/resources`
and select it with `logging.config` as above:

```xml
<configuration>
    <appender name="STDERR" class="ch.qos.logback.core.ConsoleAppender">
        <target>System.err</target>
        <encoder>
            <pattern>%level %logger - %msg%n</pattern>
        </encoder>
    </appender>
    <root level="INFO">
        <appender-ref ref="STDERR"/>
    </root>
</configuration>
```

Custom logging configurations and alternative logging systems must also use stderr. Tool
implementations, libraries, startup hooks, and shutdown hooks must not print to
stdout. The starter deliberately does not rewrite global logging or banner settings.
Compile tools with `-parameters`, or use `@P(name = "...")`, to retain meaningful
argument names in their JSON schemas.

Activation is disabled by default. When enabled, `tool-bean-names` must be a
nonempty list of distinct singleton bean names. Missing names, blank names,
duplicate selections (including aliases), and beans without declared `@Tool`
methods fail startup. Duplicate protocol tool names are rejected by the core
server. No classpath scanning or automatic discovery of other tool beans occurs.
Only methods declared on the selected bean's concrete class are supported by the
current server; inherited-only tool definitions are not supported.

Spring AOP proxies (JDK and CGLIB) and other JDK proxies are rejected explicitly.
The current core server's reflection-based discovery cannot reliably register
their methods. Do not unwrap a secured or transactional proxy. Instead select an
unproxied `@Tool` facade which injects and calls the proxied service, preserving
its interceptors. The starter never invokes an underlying proxy target directly.

## Lifecycle and customization

Use this starter for a dedicated, client-launched STDIO application. The transport
is lazily constructed during Spring's lifecycle startup, once per application
context, on `ApplicationReadyEvent` after startup runners finish. Deferring until
readiness avoids racing application startup against an immediate EOF. A non-daemon
waiter keeps a non-web process alive after `main` returns.
EOF on stdin (or closing the transport) closes the application context, including
its managed resources. Closing the application also closes the transport and
releases the waiter. The session is not restartable. No `System.exit` is used:
application-created non-daemon threads must also be stopped by their owners.
EOF terminates the session; clients should await outstanding responses before
closing stdin.

A user-defined `McpServer` replaces default tool registration (and owns validation
of its tools). A user-defined `StdioMcpServerTransport` replaces the default
transport and is managed by the lifecycle; use `@Lazy` and
`@Bean(destroyMethod = "")` to defer its constructor-started threads and avoid
duplicate close calls. A user-defined `McpServerLifecycle` replaces lifecycle
management entirely. Custom transports must implement `awaitClose()` and
`close()` consistently. Keep auto-configuration disabled if managing the whole
server yourself.

## HTTP transport

Set `transport=http` to serve the same tools over stateless Streamable HTTP, on a
port of its own, using the HTTP server built into the JDK. The application does not
need to be a web application, and stdout is not reserved, so the STDIO logging and
banner settings above are not required:

```properties
langchain4j.community.mcp.server.enabled=true
langchain4j.community.mcp.server.tool-bean-names=calculator
langchain4j.community.mcp.server.transport=http
langchain4j.community.mcp.server.http.port=8090
langchain4j.community.mcp.server.http.bearer-token=${MCP_TOKEN}
```

| Property (`langchain4j.community.mcp.server.http.`) | Default     | Description                                                        |
|-----------------------------------------------------|-------------|--------------------------------------------------------------------|
| `host`                                              | `127.0.0.1` | The address to bind to; use `0.0.0.0` to accept remote connections |
| `port`                                              | `8080`      | The port to listen on; `0` picks a free port                       |
| `path`                                              | `/mcp`      | The path of the MCP endpoint                                       |
| `allowed-origins`                                   | none        | Origins whose browser requests are accepted; others get `403`      |
| `bearer-token`                                      | none        | Requests without `Authorization: Bearer <token>` get `401`         |
| `max-threads`                                       | `64`        | The maximum number of requests handled concurrently                |
| `virtual-threads`                                   | `false`     | Handle each request on a virtual thread (Java 21 or later)         |

The server starts listening while the context starts and stops when it closes; its
non-daemon dispatcher thread keeps a non-web process alive. Without `bearer-token`
or an authenticator, every client that can reach the port can call the tools. Read
the token from the environment or a secret store, never from a committed file. A
`bearer-token` that is blank or an unresolved `${...}` placeholder, as when its
variable is empty or not set, fails startup instead of serving without
authentication. To check other credentials (e.g. verify a JWT), define an
`McpHttpAuthenticator` bean instead of `bearer-token`; setting both fails startup.
The transport provides no TLS: put it behind a reverse proxy that terminates TLS
before exposing it to a network. A user-defined `JdkHttpMcpServerTransport` replaces
the default one.

The default port `8080` is also the default `server.port` of a Spring Boot web
application: there, set `http.port` to a different port. Or mount `McpHttpHandler`
on the existing server instead (see the module documentation) and leave this starter
disabled.

This starter does not add OAuth, model configuration, or agent orchestration.
