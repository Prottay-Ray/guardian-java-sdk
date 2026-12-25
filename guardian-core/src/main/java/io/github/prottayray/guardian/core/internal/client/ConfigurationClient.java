package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Loads the configuration from guardian-server, page by page. */
public final class ConfigurationClient {

    private static final String PATH = "/sdk/v1/flow-versions?limit=100";
    private static final String CONTRACT_VERSION = "1";
    private static final int MAX_RESTARTS = 3;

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
     * Loads all pages.
     *
     * @param knownSnapshotId the configuration that the caller already has, or null
     * @return empty when nothing changed since then
     */
    public Optional<ConfigurationDocument> load(@Nullable String knownSnapshotId) throws ConfigurationLoadException {
        int restarts = 0;
        while (true) {
            try {
                return loadPages(knownSnapshotId);
            } catch (ConfigurationLoadException exception) {
                if (exception.getReason() != Reason.SNAPSHOT_CHANGED || restarts == MAX_RESTARTS) {
                    throw exception;
                }
                restarts++;
            }
        }
    }

    private Optional<ConfigurationDocument> loadPages(@Nullable String knownSnapshotId)
            throws ConfigurationLoadException {
        HttpResponse<byte[]> response = httpClient.get(PATH, knownSnapshotId);
        if (response.statusCode() == HttpURLConnection.HTTP_NOT_MODIFIED) {
            return Optional.empty();
        }
        Page first = readPage(response);
        List<JsonObject> flowVersions = new ArrayList<>(first.flowVersions());
        Page page = first;
        while (page.nextCursor() != null) {
            page = nextPage(first.snapshotId(), page.nextCursor());
            flowVersions.addAll(page.flowVersions());
        }
        return Optional.of(new ConfigurationDocument(
                first.snapshotId(),
                first.environment(),
                first.audienceId(),
                List.copyOf(flowVersions),
                first.clockDifference()));
    }

    private Page nextPage(String snapshotId, String cursor) throws ConfigurationLoadException {
        Page page =
                readPage(httpClient.get(PATH + "&cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8), null));
        if (!page.snapshotId().equals(snapshotId)) {
            throw new ConfigurationLoadException(
                    Reason.SNAPSHOT_CHANGED, "The configuration changed between two pages");
        }
        if (cursor.equals(page.nextCursor())) {
            throw new ConfigurationLoadException(Reason.INVALID_ANSWER, "The server repeats the same page");
        }
        return page;
    }

    private Page readPage(HttpResponse<byte[]> response) throws ConfigurationLoadException {
        Instant receivedAt = clock.instant();
        if (response.statusCode() != HttpURLConnection.HTTP_OK) {
            throw ErrorAnswer.toException(response, receivedAt);
        }
        ErrorAnswer.requireJson(response);
        try {
            JsonObject page = JsonObject.read(response.body());
            requireKnownContract(page.required("contractVersion", JsonType.TEXT));
            return Page.read(page, receivedAt);
        } catch (JsonException exception) {
            throw new ConfigurationLoadException(
                    Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
        }
    }

    private static void requireKnownContract(String contractVersion) throws ConfigurationLoadException {
        if (!CONTRACT_VERSION.equals(contractVersion)) {
            throw new ConfigurationLoadException(
                    Reason.UNSUPPORTED_CONTRACT,
                    "guardian-server uses version " + contractVersion + " of the configuration contract, and this SDK"
                            + " knows only version " + CONTRACT_VERSION);
        }
    }

    private record Page(
            String snapshotId,
            JsonObject environment,
            @Nullable String audienceId,
            List<JsonObject> flowVersions,
            @Nullable String nextCursor,
            Duration clockDifference) {

        static Page read(JsonObject page, Instant receivedAt) throws JsonException {
            return new Page(
                    page.required("snapshotId", JsonType.TEXT),
                    page.required("environment", JsonType.OBJECT),
                    page.optional("audienceId", JsonType.TEXT).orElse(null),
                    page.required("items", JsonType.listOf(JsonType.OBJECT)),
                    page.optional("nextCursor", JsonType.TEXT).orElse(null),
                    Duration.between(page.required("deliveredAt", JsonType.TIME), receivedAt));
        }
    }
}
