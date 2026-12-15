package dev.langchain4j.community.mcp.server.transport;

import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Decides whether an HTTP request sent to the MCP endpoint is authenticated. Requests that are not are answered
 * with {@code 401 Unauthorized} by {@link McpHttpHandler}, before they reach the {@code McpServer}.
 *
 * <p>Use {@link #bearerToken(String)} or {@link #bearerToken(Predicate)} for the common case of a client sending
 * {@code Authorization: Bearer <token>}, or implement this interface to check any other credentials, for example:
 *
 * <pre>{@code
 * McpHttpAuthenticator jwt = McpHttpAuthenticator.bearerToken(token -> jwtVerifier.isValid(token));
 * McpHttpAuthenticator apiKey = headers -> apiKeyStore.isValid(headers.apply("X-API-Key"));
 * }</pre>
 *
 * <p>Clients must be configured with the credentials, e.g. with a custom {@code Authorization} header. This is not
 * the OAuth flow of the MCP authorization specification: there is no discovery of an authorization server.
 *
 * <p>Implementations are called on the thread that handles the request, possibly by several threads at the same time,
 * so they must be thread-safe. If they do blocking I/O (e.g. a call to a token store), run the handler on a thread
 * that may block. To reject a request, return {@code false}: an exception thrown by an implementation is not
 * treated as a rejection, {@link JdkHttpMcpServerTransport} answers it with {@code 500 Internal Server Error}.
 *
 * <p>The transport provides no TLS: send credentials over HTTPS only, e.g. behind a reverse proxy that terminates it.
 */
@FunctionalInterface
public interface McpHttpAuthenticator {

    /**
     * @param headers looks up a request header by name, case-insensitively; returns {@code null} when absent
     * @return {@code true} if the request may be served
     */
    boolean authenticate(Function<String, String> headers);

    /**
     * @return the value of the {@code WWW-Authenticate} header sent with a {@code 401 Unauthorized} response,
     * or {@code null} to send none
     */
    default @Nullable String challenge() {
        return null;
    }

    /**
     * Accepts requests that carry {@code Authorization: Bearer <expectedToken>}. Tokens are compared in constant
     * time. Load the token from the environment or a secret manager rather than hardcoding it. Rejected requests
     * get the {@code WWW-Authenticate: Bearer} challenge.
     *
     * @param expectedToken the token clients must send, without leading or trailing whitespace
     */
    static McpHttpAuthenticator bearerToken(String expectedToken) {
        ensureNotBlank(expectedToken, "expectedToken");
        if (!expectedToken.equals(expectedToken.trim())) {
            throw new IllegalArgumentException(
                    "expectedToken must not start or end with whitespace, e.g. a line break read from a file");
        }
        byte[] expected = expectedToken.getBytes(StandardCharsets.UTF_8);
        return bearerToken(token -> MessageDigest.isEqual(expected, token.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Accepts requests that carry {@code Authorization: Bearer <token>} for which {@code tokenValidator} returns
     * {@code true}, e.g. to look tokens up in a store or to verify a JWT. Rejected requests get the
     * {@code WWW-Authenticate: Bearer} challenge.
     *
     * @param tokenValidator called with the token, never with {@code null} or a blank string. Return {@code false}
     *                       for a token that is not valid (e.g. expired), instead of throwing an exception.
     */
    static McpHttpAuthenticator bearerToken(Predicate<String> tokenValidator) {
        ensureNotNull(tokenValidator, "tokenValidator");
        return new McpHttpAuthenticator() {

            @Override
            public boolean authenticate(Function<String, String> headers) {
                String authorization = headers.apply("Authorization");
                // the scheme is case-insensitive (RFC 9110, section 11.1)
                if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    return false;
                }
                String token = authorization.substring(7).trim();
                return !token.isEmpty() && tokenValidator.test(token);
            }

            @Override
            public String challenge() {
                return "Bearer";
            }
        };
    }
}
