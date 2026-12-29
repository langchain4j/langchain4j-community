package dev.langchain4j.community.mcp.server.spring;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(McpServerProperties.CONFIG_PREFIX)
public class McpServerProperties {

    public static final String CONFIG_PREFIX = "langchain4j.community.mcp.server";

    /** Whether to start the MCP server over the selected transport. */
    private boolean enabled;

    /** Names of Spring singleton beans whose declared @Tool methods should be exposed. */
    private List<String> toolBeanNames = new ArrayList<>();

    /** The transport serving the MCP server. */
    private Transport transport = Transport.STDIO;

    /** Settings of the HTTP transport, used when transport is HTTP. */
    private final Http http = new Http();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getToolBeanNames() {
        return toolBeanNames;
    }

    public void setToolBeanNames(List<String> toolBeanNames) {
        this.toolBeanNames = toolBeanNames;
    }

    public Transport getTransport() {
        return transport;
    }

    public void setTransport(Transport transport) {
        this.transport = transport;
    }

    public Http getHttp() {
        return http;
    }

    public enum Transport {
        /** A client-launched process; the application closes when stdin reaches EOF. */
        STDIO,
        /** A stateless Streamable HTTP server on its own port, served by the JDK HTTP server. */
        HTTP
    }

    public static class Http {

        /** The address to bind to; use 0.0.0.0 to accept remote connections. */
        private String host = "127.0.0.1";

        /** The port to listen on; 0 picks a free port. */
        private int port = 8080;

        /** The path of the MCP endpoint. */
        private String path = "/mcp";

        /** Origins whose browser requests are accepted; requests from other origins are rejected with 403. */
        private List<String> allowedOrigins = new ArrayList<>();

        /**
         * The token clients must send as "Authorization: Bearer <token>"; requests without it are rejected with 401.
         * Set it from an environment variable or a secret store, never in a committed file. A blank value or an
         * unresolved placeholder fails startup.
         */
        private String bearerToken;

        /** The maximum number of requests handled concurrently; ignored when virtual-threads is enabled. */
        private int maxThreads = 64;

        /** Whether to handle each request on its own virtual thread (Java 21 or later). */
        private boolean virtualThreads;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        public String getBearerToken() {
            return bearerToken;
        }

        public void setBearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
        }

        public int getMaxThreads() {
            return maxThreads;
        }

        public void setMaxThreads(int maxThreads) {
            this.maxThreads = maxThreads;
        }

        public boolean isVirtualThreads() {
            return virtualThreads;
        }

        public void setVirtualThreads(boolean virtualThreads) {
            this.virtualThreads = virtualThreads;
        }
    }
}
