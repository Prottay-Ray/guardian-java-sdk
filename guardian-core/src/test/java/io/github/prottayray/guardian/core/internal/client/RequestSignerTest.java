package io.github.prottayray.guardian.core.internal.client;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The vectors are a copy of {@code src/test/resources/hmac-vectors.json} in guardian-server. */
class RequestSignerTest {

    @ParameterizedTest
    @MethodSource("vectors")
    void whenRequestIsSigned_thenItMatchesTheVectorOfTheServer(JsonObject vector) throws JsonException {
        String audienceId = vector.optional("audienceId", JsonType.TEXT).orElse(null);
        ServerConnection connection = new ServerConnection(
                URI.create("https://guardian.example.com"),
                text(vector, "serviceName"),
                text(vector, "credentialId"),
                CredentialSecret.parse(text(vector, "secret")).orElseThrow(),
                audienceId,
                text(vector, "instanceId"));
        String query = text(vector, "query");
        URI uri = URI.create(connection.serverUrl() + text(vector, "path") + (query.isEmpty() ? "" : "?" + query));

        Map<String, String> headers = new RequestSigner(connection)
                .headers(
                        text(vector, "method"),
                        uri,
                        text(vector, "body"),
                        Long.parseLong(text(vector, "timestamp")),
                        text(vector, "nonce"));

        assertThat(headers).containsEntry("X-Signature", text(vector, "signature"));
        assertThat(headers.get("X-Audience-ID")).isEqualTo(audienceId);
    }

    static List<JsonObject> vectors() throws IOException, JsonException {
        try (InputStream file = RequestSignerTest.class.getResourceAsStream("/hmac-vectors.json")) {
            return JsonObject.read(file.readAllBytes()).required("vectors", JsonType.listOf(JsonType.OBJECT));
        }
    }

    private static String text(JsonObject vector, String name) throws JsonException {
        return vector.required(name, JsonType.TEXT);
    }
}
