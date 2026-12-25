package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ConfigurationCompilerTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final String BROKEN = "\"request.path = '/bookings'\"";

    private final ConfigurationCompiler compiler =
            new ConfigurationCompiler("booking-service", Clock.fixed(NOW, ZoneOffset.UTC));
    private Configuration current;

    @Test
    void whenVersionIsValid_thenItIsCompiledCompletely() throws JsonException {
        use(SampleFlow.of(1, 10));

        assertThat(current.unusableVersions()).isEmpty();
        assertThat(current.environment()).isEqualTo(new Environment(1, "Development", EnvironmentType.DEVELOPMENT));
        Flow flow = current.flow(1).orElseThrow();
        assertThat(flow.enabled()).isTrue();
        assertThat(flow.enforcementMode()).isEqualTo(EnforcementMode.ENFORCE);
        FlowVersion version = flow.version(10).orElseThrow();
        assertThat(version.connectors()).containsExactly(new Connector(1, 2));
        Stage booking = version.stages().get(0);
        assertThat(booking.state())
                .isEqualTo(new Stage.StoredState(StoragePolicy.CLIENT, Duration.ofMinutes(5), Set.of("bookingId")));
        assertThat(booking.identifier().resolutionPolicy()).isEqualTo(ResolutionPolicy.INITIALIZE);
        Stage payment = version.stages().get(1);
        assertThat(payment.validator().delayMax()).isEqualTo(Duration.ofMinutes(1));
        assertThat(payment.state()).isNull();
        assertThat(payment.validator().requestValidator()).hasToString("request.body.bookingId == context.bookingId");
        assertThat(version.stages()).extracting(Stage::ownedByThisService).containsExactly(true, false);
    }

    @Test
    void whenNewVersionIsBroken_thenNewRunsKeepTheLastOneThatWorked() throws JsonException {
        use(published(10, 10));
        use(published(10, 11), published(11, 11).with("requestMatcher", BROKEN));

        assertThat(versionForNewRuns(NOW)).contains(10L);
        assertThat(current.flow(1).orElseThrow().version(11)).isEmpty();
        assertThat(current.unusableVersions()).singleElement().satisfies(unusable -> {
            assertThat(unusable.flowName()).isEqualTo("Flow 1");
            assertThat(unusable.versionId()).isEqualTo(11);
            assertThat(unusable.problem()).startsWith("An expression of stage \"Create booking\" does not compile: ");
        });
    }

    @Test
    void whenInstanceStartsWithBrokenVersion_thenNewRunsUseThePreviousOne() throws JsonException {
        use(
                published(10, 11).with("previousVersionId", "10"),
                published(11, 11).with("previousVersionId", "10").with("requestMatcher", BROKEN));

        assertThat(versionForNewRuns(NOW)).contains(10L);
    }

    @Test
    void whenOnlyVersionIsBroken_thenOtherFlowsAndSettingsStillApply() throws JsonException {
        use(SampleFlow.of(1, 10), SampleFlow.of(2, 20));
        use(
                SampleFlow.of(1, 11).with("requestMatcher", BROKEN),
                SampleFlow.of(2, 20).with("enabled", "false").with("enforcementMode", "\"MONITOR\""));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        Flow other = current.flow(2).orElseThrow();
        assertThat(other.enabled()).isFalse();
        assertThat(other.enforcementMode()).isEqualTo(EnforcementMode.MONITOR);
        assertThat(other.versionForNewRuns(NOW)).isPresent();
    }

    @Test
    void whenStageBeforeAnotherHasNoTtl_thenVersionCannotBeUsed() throws JsonException {
        use(SampleFlow.of(1, 10).with("ttlMs", "null"));

        assertThat(current.unusableVersions())
                .singleElement()
                .satisfies(unusable -> assertThat(unusable.problem()).isEqualTo("stages[0].ttlMs is missing"));
    }

    @Test
    void whenVersionNeedsRedis_thenItCannotBeUsedAndTheProblemSaysWhy() throws JsonException {
        use(SampleFlow.of(1, 10).with("storagePolicy", "\"SERVER\""), SampleFlow.of(2, 20));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        assertThat(current.flow(2).orElseThrow().versionForNewRuns(NOW)).isPresent();
        assertThat(current.unusableVersions())
                .singleElement()
                .satisfies(unusable -> assertThat(unusable.problem())
                        .startsWith("Stage \"Create booking\" uses the storage policy SERVER")
                        .contains("cannot store runs in Redis yet"));
    }

    @Test
    void whenConnectorLeadsNowhere_thenVersionCannotBeUsed() throws JsonException {
        use(SampleFlow.of(1, 10).with("toStageId", "3"));

        assertThat(current.unusableVersions()).hasSize(1);
    }

    @Test
    void whenNewVersionIsNotInEffectYet_thenNewRunsUseThePreviousOneUntilThen() throws JsonException {
        Duration clockDifference = Duration.ofMinutes(-3);
        use(
                clockDifference,
                published(10, 11)
                        .with("effectiveAt", "\"2026-12-25T12:04:00Z\"")
                        .with("previousVersionId", "10"),
                published(11, 11)
                        .with("effectiveAt", "\"2026-12-25T12:04:00Z\"")
                        .with("previousVersionId", "10"));

        assertThat(versionForNewRuns(NOW.plusSeconds(59))).contains(10L);
        assertThat(versionForNewRuns(NOW.plusSeconds(60))).contains(11L);
    }

    @Test
    void whenFirstVersionIsNotInEffectYet_thenNoRunsStartUntilThen() throws JsonException {
        use(SampleFlow.of(1, 10).with("effectiveAt", "\"2026-12-25T12:01:00Z\""));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        assertThat(versionForNewRuns(NOW.plusSeconds(60))).contains(10L);
    }

    @Test
    void whenPublishedVersionDoesNotUseThisService_thenNoRunsStartHere() throws JsonException {
        use(published(10, 10));
        use(published(10, 11).with("previousVersionId", "10"));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        assertThat(current.flow(1).orElseThrow().version(10)).isPresent();
        assertThat(current.unusableVersions()).isEmpty();
    }

    @Test
    void whenOnlySettingChanges_thenVersionIsNotCompiledAgain() throws JsonException {
        use(SampleFlow.of(1, 10));
        FlowVersion before = current.flow(1).orElseThrow().version(10).orElseThrow();
        use(SampleFlow.of(1, 10).with("enforcementMode", "\"MONITOR\""));

        Flow after = current.flow(1).orElseThrow();
        assertThat(after.version(10).orElseThrow()).isSameAs(before);
        assertThat(after.enforcementMode()).isEqualTo(EnforcementMode.MONITOR);
    }

    @Test
    void whenSettingCannotBeRead_thenWholeDocumentIsRejected() {
        assertThatExceptionOfType(JsonException.class)
                .isThrownBy(() -> use(SampleFlow.of(1, 10).with("enforcementMode", "\"STRICT\"")))
                .withMessage("flow.enforcementMode has the unknown value STRICT");
    }

    private static SampleFlow published(long versionId, long publishedVersionId) {
        return SampleFlow.of(1, versionId).with("publishedVersionId", publishedVersionId + " ");
    }

    private Optional<Long> versionForNewRuns(Instant time) {
        return current.flow(1).orElseThrow().versionForNewRuns(time).map(FlowVersion::id);
    }

    private void use(SampleFlow... flowVersions) throws JsonException {
        use(Duration.ZERO, flowVersions);
    }

    private void use(Duration clockDifference, SampleFlow... flowVersions) throws JsonException {
        List<JsonObject> items = new ArrayList<>();
        for (SampleFlow flowVersion : flowVersions) {
            items.add(read(flowVersion.json()));
        }
        JsonObject environment = read("{\"id\": 1, \"name\": \"Development\", \"type\": \"DEVELOPMENT\"}");
        current = compiler.compile(
                new ConfigurationDocument("snapshot", environment, null, items, clockDifference), current);
    }

    private static JsonObject read(String json) throws JsonException {
        return JsonObject.read(json.getBytes(StandardCharsets.UTF_8));
    }
}
