package io.github.prottayray.guardian.core.internal.client;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Creates the headers that prove to guardian-server who sent a request. Its {@code docs/api.md} describes the signature. */
final class RequestSigner {

    private static final String SCHEME = "GUARDIAN-HMAC-SHA256-V1";

    private final ServerConnection connection;

    RequestSigner(ServerConnection connection) {
        this.connection = connection;
    }

    Map<String, String> headers(String method, URI uri, String body, long timestamp, String nonce) {
        String audienceId = Objects.requireNonNullElse(connection.audienceId(), "");
        String signedText = String.join(
                "\n",
                SCHEME,
                method,
                uri.getRawPath(),
                sortedQuery(uri),
                sha256(body),
                connection.serviceName(),
                connection.credentialId(),
                Long.toString(timestamp),
                nonce,
                connection.instanceId(),
                audienceId);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Service-Name", connection.serviceName());
        headers.put("X-Credential-ID", connection.credentialId());
        headers.put("X-Instance-Identifier", connection.instanceId());
        headers.put("X-Timestamp", Long.toString(timestamp));
        headers.put("X-Nonce", nonce);
        headers.put("X-Signature", connection.credentialSecret().sign(signedText));
        if (!audienceId.isEmpty()) {
            headers.put("X-Audience-ID", audienceId);
        }
        return headers;
    }

    private static String sortedQuery(URI uri) {
        String[] parameters = Objects.requireNonNullElse(uri.getRawQuery(), "").split("&");
        Arrays.sort(parameters);
        return String.join("&", parameters);
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Every Java runtime supports SHA-256", exception);
        }
    }
}
