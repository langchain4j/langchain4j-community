package dev.langchain4j.community.mcp.server.transport;

import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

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
 * The transport provides no TLS: send credentials over HTTPS only, e.g. behind a reverse proxy that terminates it.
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
    default String challenge() {
        return null;
    }

    /**
     * Accepts requests that carry {@code Authorization: Bearer <expectedToken>}. Tokens are compared in constant
     * time. Load the token from the environment or a secret manager rather than hardcoding it.
     *
     * @param expectedToken the token clients must send
     */
    static McpHttpAuthenticator bearerToken(String expectedToken) {
        byte[] expected = ensureNotBlank(expectedToken, "expectedToken").getBytes(StandardCharsets.UTF_8);
        return bearerToken(token -> MessageDigest.isEqual(expected, token.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Accepts requests that carry {@code Authorization: Bearer <token>} for which {@code tokenValidator} returns
     * {@code true}, e.g. to look tokens up in a store or to verify a JWT.
     *
     * @param tokenValidator called with the token, never with {@code null} or a blank string
     */
    static McpHttpAuthenticator bearerToken(Predicate<String> tokenValidator) {
        ensureNotNull(tokenValidator, "tokenValidator");
        return new McpHttpAuthenticator() {

            @Override
            public boolean authenticate(Function<String, String> headers) {
                String authorization = headers.apply("Authorization");
                if (authorization == null || authorization.length() <= 7) {
                    return false;
                }
                // the scheme is case-insensitive (RFC 9110, section 11.1)
                if (!authorization.substring(0, 7).toLowerCase(Locale.ROOT).equals("bearer ")) {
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
