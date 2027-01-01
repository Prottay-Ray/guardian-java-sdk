package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.Connections;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/*
 * Reads what guardian-server delivers and writes it again. When both are equal, no field was misunderstood or left out.
 * The file is a copy of the one in guardian-server.
 */
class DeliveryExamplesTest {

    private static final Map<String, Object> EXAMPLES = examples();

    private FakeGuardianServer server;
    private ConfigurationClient client;

    private static Map<String, Object> examples() {
        try (InputStream file = DeliveryExamplesTest.class.getResourceAsStream("/delivery-examples.json")) {
            return map(JsonReader.read(file.readAllBytes()));
        } catch (IOException | JsonException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @BeforeEach
    void startServer() throws IOException {
        server = FakeGuardianServer.start();
        client = Connections.clientOf(server);
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    static Stream<Map<String, Object>> settings() {
        return list(EXAMPLES.get("settings")).stream();
    }

    @ParameterizedTest
    @MethodSource("settings")
    void whenSettingsAreDelivered_thenEveryFieldIsRead(Map<String, Object> example) throws Exception {
        Map<String, Object> answer = map(example.get("answer"));
        server.answerNext(200, "application/json", text(answer));

        DeliveredSettings delivered = client.loadSettings(null).orElseThrow();
        FlowSettings settings = new SettingsReader(null, id -> true)
                .read(new DeliveredSettings(
                        delivered.snapshotId(),
                        delivered.environment(),
                        delivered.audienceId(),
                        delivered.flows(),
                        Duration.ZERO));

        Map<String, Object> read = new LinkedHashMap<>(answer);
        read.put("snapshotId", delivered.snapshotId());
        read.put("audienceId", delivered.audienceId());
        read.put(
                "environment",
                Map.of(
                        "id", settings.environment().id(),
                        "name", settings.environment().name(),
                        "type", settings.environment().type().name()));
        read.put(
                "flows",
                settings.flows().stream().map(DeliveryExamplesTest::describe).toList());
        assertThat(read).isEqualTo(answer);
    }

    private static Map<String, Object> describe(FlowSetting flow) {
        return values(
                "id", flow.flowId(),
                "projectId", flow.projectId(),
                "name", flow.flowName(),
                "enabled", flow.enabled(),
                "enforcementMode", flow.enforcementMode().name(),
                "publishedVersionId", textOf(flow.publishedVersionId()),
                "nextVersionId", textOf(flow.nextVersionId()),
                "previousVersionId", textOf(flow.previousVersionId()),
                "versionIds", flow.versionIds().stream().map(UUID::toString).toList());
    }

    private static String textOf(UUID id) {
        return id == null ? null : id.toString();
    }

    static Stream<Map<String, Object>> versions() {
        return list(EXAMPLES.get("versions")).stream();
    }

    @ParameterizedTest
    @MethodSource("versions")
    void whenVersionsAreDelivered_thenEveryFieldIsRead(Map<String, Object> example) throws Exception {
        server.answerNext(200, "application/json", text(example.get("answer")));

        List<JsonObject> versions = client.loadVersions(List.of(new UUID(0, 1)));

        FlowVersionReader reader = new FlowVersionReader("booking", new SharedExpressions());
        List<Map<String, Object>> expected = list(map(example.get("answer")).get("items"));
        assertThat(versions).hasSameSizeAs(expected);
        for (int i = 0; i < versions.size(); i++) {
            assertThat(describe(reader.read(versions.get(i)), expected.get(i))).isEqualTo(expected.get(i));
        }
    }

    private static Map<String, Object> describe(FlowVersion version, Map<String, Object> delivered) {
        List<Map<String, Object>> stages = list(delivered.get("stages"));
        return values(
                "flowVersionId",
                version.id().toString(),
                "version",
                version.number(),
                "requires",
                List.of(),
                "contextPropagationEnabled",
                version.contextPropagationEnabled(),
                "sharesRequests",
                version.sharesRequests(),
                "stages",
                version.stages().stream()
                        .map(stage ->
                                describe(stage, stages.get(version.stages().indexOf(stage))))
                        .toList(),
                "connectors",
                version.connectors().stream()
                        .map(connector ->
                                Map.of("fromStageKey", connector.fromStageKey(), "toStageKey", connector.toStageKey()))
                        .toList());
    }

    private static Map<String, Object> describe(Stage stage, Map<String, Object> delivered) {
        Stage.StoredState state = stage.state();
        assertThat(stage.ownedByThisService()).isEqualTo("booking".equals(delivered.get("serviceName")));
        return values(
                "stageKey", stage.key(),
                "serviceName", delivered.get("serviceName"),
                "name", stage.name(),
                "storagePolicy", state != null ? state.storagePolicy().name() : stage.storesEnd() ? "SERVER" : null,
                "ttlMs", state == null ? null : state.timeToLive().toMillis(),
                "contextKeys",
                        state == null || state.contextKeys() == null
                                ? null
                                : state.contextKeys().stream().sorted().toList(),
                "identifier",
                        values(
                                "requestMatcher", source(stage.identifier().requestMatcher()),
                                "resolutionPolicy",
                                        stage.identifier().resolutionPolicy().name(),
                                "lookupParams", source(stage.identifier().lookupParams()),
                                "indexParams", source(stage.identifier().indexParams())),
                "validator", describe(stage.validator()));
    }

    private static Map<String, Object> describe(StageValidator validator) {
        return values(
                "delayMinMs",
                validator.delayMin().toMillis(),
                "delayMaxMs",
                validator.delayMax() == null ? null : validator.delayMax().toMillis(),
                "repeatMin",
                validator.repeatMin(),
                "repeatMax",
                validator.repeatMax(),
                "requestValidator",
                source(validator.requestValidator()),
                "responseValidator",
                source(validator.responseValidator()));
    }

    private static @Nullable String source(@Nullable Expression expression) {
        return expression == null ? null : expression.toString();
    }

    @Test
    void whenServerAnswersWithError_thenLogNamesItsCode() {
        for (Map<String, Object> example : list(EXAMPLES.get("errors"))) {
            Map<String, Object> answer = map(example.get("answer"));
            server.answerNext(((Long) example.get("status")).intValue(), "application/problem+json", text(answer));

            assertThatExceptionOfType(ConfigurationLoadException.class)
                    .isThrownBy(() -> client.loadSettings(null))
                    .withMessageContaining("status " + example.get("status") + " " + answer.get("code"));
        }
    }

    private static Map<String, Object> values(@Nullable Object... namesAndValues) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            values.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return values;
    }

    private static String text(Object json) {
        return new String(JsonWriter.write(json), StandardCharsets.UTF_8);
    }

    // JSON has only texts as names.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    // The same. A file with something else in the list is wrong, and its test fails.
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }
}
