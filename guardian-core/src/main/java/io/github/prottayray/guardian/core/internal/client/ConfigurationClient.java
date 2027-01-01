package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.net.HttpURLConnection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public final class ConfigurationClient implements ConfigurationDelivery, StateReceiver {

    // The server delivers no more in one answer.
    public static final int MAX_VERSIONS = 100;

    private static final String SETTINGS_PATH = "/sdk/v1/flows";
    private static final String VERSIONS_PATH = "/sdk/v1/flow-versions?ids=";
    private static final String STATE_PATH = "/sdk/v1/instance-state";
    private static final int FIRST_ERROR_STATUS = 300;
    private static final String CONTRACT_VERSION = "1";

    private final SignedHttpClient httpClient;
    private final Clock clock;
    private final String serviceName;

    public ConfigurationClient(ServerConnection connection, Duration requestTimeout, Clock clock) {
        this.httpClient = new SignedHttpClient(connection, requestTimeout, clock);
        this.clock = clock;
        this.serviceName = connection.serviceName();
    }

    @Override
    public String serviceName() {
        return serviceName;
    }

    @Override
    public Optional<DeliveredSettings> loadSettings(@Nullable String completeSnapshotId)
            throws ConfigurationLoadException {
        ServerAnswer response = httpClient.get(SETTINGS_PATH, completeSnapshotId);
        if (response.status() == HttpURLConnection.HTTP_NOT_MODIFIED) {
            if (completeSnapshotId == null) {
                throw new ConfigurationLoadException(
                        Reason.INVALID_ANSWER,
                        response.uri().getAuthority() + " answered that nothing changed, although this application did"
                                + " not ask for changes. Only a proxy does this");
            }
            return Optional.empty();
        }
        Instant receivedAt = clock.instant();
        return Optional.of(read(response, receivedAt, answer -> toSettings(answer, receivedAt)));
    }

    @Override
    public List<JsonObject> loadVersions(List<UUID> ids) throws ConfigurationLoadException {
        String list = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        return read(
                httpClient.get(VERSIONS_PATH + list, null),
                clock.instant(),
                answer -> answer.required("items", JsonType.listOf(JsonType.OBJECT)));
    }

    @Override
    public boolean receive(String json) throws ConfigurationLoadException {
        ServerAnswer answer = httpClient.post(STATE_PATH, json);
        if (answer.status() >= FIRST_ERROR_STATUS && answer.status() != HttpURLConnection.HTTP_BAD_REQUEST) {
            throw ErrorAnswer.toException(answer, clock.instant());
        }
        return answer.status() != HttpURLConnection.HTTP_BAD_REQUEST;
    }

    @Override
    public void disconnect() {
        httpClient.disconnect();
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

    private static <T> T read(ServerAnswer response, Instant receivedAt, AnswerReader<T> reader)
            throws ConfigurationLoadException {
        if (response.status() != HttpURLConnection.HTTP_OK) {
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

    @FunctionalInterface
    private interface AnswerReader<T> {
        T read(JsonObject answer) throws JsonException, ConfigurationLoadException;
    }
}
