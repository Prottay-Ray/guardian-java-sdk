package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.net.HttpURLConnection;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Loads the settings of all flows and single flow versions from guardian-server. */
public final class ConfigurationClient {

    /** How many versions the server delivers in one answer. */
    public static final int MAX_VERSIONS = 100;

    private static final String SETTINGS_PATH = "/sdk/v1/flows";
    private static final String VERSIONS_PATH = "/sdk/v1/flow-versions?ids=";
    private static final String CONTRACT_VERSION = "1";

    private final SignedHttpClient httpClient;
    private final Clock clock;
    private final String serviceName;

    public ConfigurationClient(ServerConnection connection, Duration requestTimeout, Clock clock) {
        this.httpClient = new SignedHttpClient(connection, requestTimeout, clock);
        this.clock = clock;
        this.serviceName = connection.serviceName();
    }

    /** The service that this application is. */
    public String serviceName() {
        return serviceName;
    }

    /**
     * Loads what all flows do now.
     *
     * @param completeSnapshotId the settings that this instance uses with all of their versions, or null. The server
     *     shows people which instances have a version, so an instance that still misses one must not send it
     * @return empty when nothing changed since then
     */
    public Optional<DeliveredSettings> loadSettings(@Nullable String completeSnapshotId)
            throws ConfigurationLoadException {
        HttpResponse<byte[]> response = httpClient.get(SETTINGS_PATH, completeSnapshotId);
        if (response.statusCode() == HttpURLConnection.HTTP_NOT_MODIFIED) {
            return Optional.empty();
        }
        Instant receivedAt = clock.instant();
        return Optional.of(read(response, receivedAt, answer -> toSettings(answer, receivedAt)));
    }

    /**
     * Loads versions, in any order. One that is no longer in the settings is left out, because somebody can publish
     * at any moment.
     *
     * @param ids at most {@link #MAX_VERSIONS}
     */
    public List<JsonObject> loadVersions(List<Long> ids) throws ConfigurationLoadException {
        String list = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        return read(
                httpClient.get(VERSIONS_PATH + list, null),
                clock.instant(),
                answer -> answer.required("items", JsonType.listOf(JsonType.OBJECT)));
    }

    private static DeliveredSettings toSettings(JsonObject answer, Instant receivedAt)
            throws JsonException, ConfigurationLoadException {
        requireKnownContract(answer);
        return new DeliveredSettings(
                answer.required("snapshotId", JsonType.TEXT),
                answer.required("environment", JsonType.OBJECT),
                answer.optional("audienceId", JsonType.TEXT).orElse(null),
                answer.required("flows", JsonType.listOf(JsonType.OBJECT)),
                Duration.between(answer.required("deliveredAt", JsonType.TIME), receivedAt));
    }

    private static <T> T read(HttpResponse<byte[]> response, Instant receivedAt, AnswerReader<T> reader)
            throws ConfigurationLoadException {
        if (response.statusCode() != HttpURLConnection.HTTP_OK) {
            throw ErrorAnswer.toException(response, receivedAt);
        }
        ErrorAnswer.requireJson(response);
        try {
            return reader.read(JsonObject.read(response.body()));
        } catch (JsonException exception) {
            throw new ConfigurationLoadException(
                    Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
        }
    }

    private static void requireKnownContract(JsonObject answer) throws JsonException, ConfigurationLoadException {
        String contractVersion = answer.required("contractVersion", JsonType.TEXT);
        if (!CONTRACT_VERSION.equals(contractVersion)) {
            throw new ConfigurationLoadException(
                    Reason.UNSUPPORTED_CONTRACT,
                    "guardian-server uses version " + contractVersion + " of the configuration contract, and this SDK"
                            + " knows only version " + CONTRACT_VERSION);
        }
    }

    /** Takes from an answer what it is about. */
    @FunctionalInterface
    private interface AnswerReader<T> {
        T read(JsonObject answer) throws JsonException, ConfigurationLoadException;
    }
}
