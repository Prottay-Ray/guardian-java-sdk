package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion.Effect;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfigurationCompilerTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final String CREATE_BOOKING = "11111111-1111-1111-1111-111111111111";
    private static final String PAY = "22222222-2222-2222-2222-222222222222";
    private static final String BROKEN = "\"request.path = '/bookings'\"";

    private final TestConfiguration configuration = new TestConfiguration(Clock.fixed(NOW, ZoneOffset.UTC));
    private Configuration current;

    @Test
    void whenVersionIsValid_thenItIsCompiledCompletely() throws JsonException {
        use(SampleFlow.of(1, 10).with("requestValidator", "\"request.body.price > 0\""));

        assertThat(current.unusableVersions()).isEmpty();
        assertThat(current.environment()).isEqualTo(new Environment(1, "Development", EnvironmentType.DEVELOPMENT));
        Flow flow = current.flow(1).orElseThrow();
        assertThat(flow.enabled()).isTrue();
        assertThat(flow.enforcementMode()).isEqualTo(EnforcementMode.ENFORCE);
        FlowVersion version = flow.version(SampleFlow.id(10)).orElseThrow();
        assertThat(version.connectors()).containsExactly(new Connector(CREATE_BOOKING, PAY));
        Stage booking = version.stages().get(0);
        assertThat(booking.state())
                .isEqualTo(new Stage.StoredState(StoragePolicy.CLIENT, Duration.ofMinutes(5), Set.of("bookingId")));
        assertThat(booking.identifier().resolutionPolicy()).isEqualTo(ResolutionPolicy.INITIALIZE);
        Stage payment = version.stages().get(1);
        assertThat(payment.validator().delayMax()).isEqualTo(Duration.ofMinutes(1));
        assertThat(payment.state()).isNull();
        assertThat(booking.validator().requestValidator()).hasToString("request.body.price > 0");
        assertThat(payment.identifier().requestMatcher())
                .as("of another service")
                .isNull();
        assertThat(version.stages()).extracting(Stage::ownedByThisService).containsExactly(true, false);
    }

    @Test
    void whenNewVersionIsBroken_thenNewRunsKeepTheLastOneThatWorked() throws JsonException {
        use(published(10, 10));
        use(published(10, 11), published(11, 11).with("requestMatcher", BROKEN));

        assertThat(versionForNewRuns(NOW)).contains(10L);
        assertThat(current.flow(1).orElseThrow().version(SampleFlow.id(11))).isEmpty();
        assertThat(current.unusableVersions()).singleElement().satisfies(unusable -> {
            assertThat(unusable.flowName()).isEqualTo("Flow 1");
            assertThat(unusable.versionId()).isEqualTo(SampleFlow.id(11));
            assertThat(unusable.problem().kind()).isEqualTo(VersionProblem.Kind.EXPRESSION_INVALID);
            assertThat(unusable.problem().text())
                    .startsWith("An expression of stage \"Create booking\" does not compile: ");
        });
    }

    @Test
    void whenInstanceStartsWithBrokenVersion_thenNewRunsUseThePreviousOne() throws JsonException {
        use(
                published(10, 11).with("previousVersionId", 10),
                published(11, 11).with("previousVersionId", 10).with("requestMatcher", BROKEN));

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
    void whenVersionNeedsUnknownRule_thenItIsNotUsedAndTheProblemNamesTheRule() throws JsonException {
        use(published(10, 10));
        use(
                published(10, 11),
                published(11, 11).with("requires", "[\"SOMETHING_NEW\"]").with("contextPropagationEnabled", "\"new\""));

        assertThat(versionForNewRuns(NOW)).contains(10L);
        assertThat(current.unusableVersions()).singleElement().satisfies(unusable -> {
            assertThat(unusable.problem().kind()).isEqualTo(VersionProblem.Kind.RULE_UNKNOWN);
            assertThat(unusable.problem().text()).contains("[SOMETHING_NEW]").contains("Update the SDK");
        });
    }

    @Test
    void whenNoOlderVersionWasUsedYet_thenNewRunsStartWithTheNewestOlderOne() throws JsonException {
        use(newer(12), newer(11), published(10, 12), published(9, 12), published(13, 12));

        assertThat(versionForNewRuns(NOW)).contains(10L);
        assertThat(effects()).containsExactly(Effect.OLDER_VERSION, Effect.RUNS_IN_PROGRESS);
        assertThat(current.flow(1).orElseThrow().uncheckableStages(NOW)).isEmpty();
    }

    @Test
    void whenPreviousVersionCannotBeUsedAndNewOneIsNotInEffect_thenAnOlderOneGoesOnUntilThen() throws JsonException {
        use(
                published(12, 12).with("previousVersionId", 11).with("effectiveAt", "\"2026-12-25T12:01:00Z\""),
                newer(11),
                published(10, 12));

        assertThat(versionForNewRuns(NOW)).contains(10L);
        assertThat(versionForNewRuns(NOW.plusSeconds(60))).contains(12L);
        assertThat(effects()).containsExactly(Effect.RUNS_IN_PROGRESS);
    }

    @Test
    void whenNoVersionCanBeUsed_thenItsStagesAreKnown() throws JsonException {
        use(newer(12).with("toStageKey", "5"));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        assertThat(effects()).containsExactly(Effect.UNAVAILABLE);
        assertThat(current.flow(1).orElseThrow().uncheckableStages(NOW))
                .extracting(UncheckableStage::key, UncheckableStage::name)
                .containsExactly(tuple(CREATE_BOOKING, "Create booking"));
    }

    @Test
    void whenFlowIsNotEnforcedOrSwitchedOff_thenProblemSaysSo() throws JsonException {
        use(newer(12).with("enforcementMode", "\"MONITOR\"").with("enabled", "false"));

        assertThat(current.unusableVersions()).singleElement().satisfies(unusable -> {
            assertThat(unusable.enabled()).isFalse();
            assertThat(unusable.enforcementMode()).isEqualTo(EnforcementMode.MONITOR);
        });
    }

    @ParameterizedTest
    @CsvSource({"stages, 5", "serviceName, 5", "stageKey, 5", "requestMatcher, null", "requestMatcher, 5"})
    void whenStageCannotBeRecognized_thenNothingProtectsIt(String field, String value) throws JsonException {
        SampleFlow flow = newer(12);
        use(
                "stages".equals(field)
                        ? new SampleFlow(flow.json().replace("\"stages\"", "\"phases\""))
                        : flow.with("contextPropagationEnabled", "5").with(field, value));

        assertThat(effects()).containsExactly(Effect.UNPROTECTED);
    }

    private static SampleFlow newer(long versionId) {
        return published(versionId, 12).with("requires", "[\"SOMETHING_NEW\"]");
    }

    private List<Effect> effects() {
        return current.unusableVersions().stream().map(UnusableVersion::effect).toList();
    }

    @Test
    void whenStageBeforeAnotherHasNoTtl_thenVersionCannotBeUsed() throws JsonException {
        use(SampleFlow.of(1, 10).with("ttlMs", "null"));

        assertThat(current.unusableVersions())
                .singleElement()
                .satisfies(unusable -> assertThat(unusable.problem())
                        .isEqualTo(
                                new VersionProblem(VersionProblem.Kind.VERSION_INVALID, "stages[0].ttlMs is missing")));
    }

    @Test
    void whenStageWithLookupHasClientSideStorage_thenVersionCannotBeUsedAndTheProblemSaysWhy() throws JsonException {
        assertThat(problemOfLookup("resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", "{'id': [request.body.id]}"))
                .startsWith("Stage \"webhook\" finds its run with a lookup and has client-side storage")
                .contains("Use server-side storage");
    }

    @Test
    void whenLookupHasNoParameters_thenVersionCannotBeUsed() throws JsonException {
        assertThat(problemOfLookup("resolutionPolicy", "COOKIE_OR_IDENTIFIER", "storagePolicy", "SERVER"))
                .isEqualTo("Stage \"webhook\" finds its run with a lookup, but has no lookup parameters");
    }

    private String problemOfLookup(String... settings) throws JsonException {
        use(FlowBuilder.flow(1)
                .stage("pay", "storagePolicy", "SERVER")
                .stage("webhook", settings)
                .stage("confirm")
                .build());
        assertThat(versionForNewRuns(NOW)).isEmpty();
        return current.unusableVersions().get(0).problem().text();
    }

    @Test
    void whenConnectorLeadsNowhere_thenVersionCannotBeUsed() throws JsonException {
        use(SampleFlow.of(1, 10).with("toStageKey", "\"3\""));

        assertThat(current.unusableVersions()).hasSize(1);
    }

    @Test
    void whenNewVersionIsNotInEffectYet_thenNewRunsUseThePreviousOneUntilThen() throws JsonException {
        Duration clockDifference = Duration.ofMinutes(-3);
        use(
                clockDifference,
                published(10, 11)
                        .with("effectiveAt", "\"2026-12-25T12:04:00Z\"")
                        .with("previousVersionId", 10),
                published(11, 11)
                        .with("effectiveAt", "\"2026-12-25T12:04:00Z\"")
                        .with("previousVersionId", 10));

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
        use(published(10, 11).with("previousVersionId", 10));

        assertThat(versionForNewRuns(NOW)).isEmpty();
        assertThat(current.flow(1).orElseThrow().version(SampleFlow.id(10))).isPresent();
        assertThat(current.unusableVersions()).isEmpty();
    }

    @Test
    void whenIdOfFlowCannotBeRead_thenWholeAnswerIsRejected() throws JsonException {
        DeliveredSettings settings = new DeliveredSettings(
                "snapshot",
                TestConfiguration.json("{\"id\": 1, \"name\": \"Development\", \"type\": \"DEVELOPMENT\"}"),
                null,
                List.of(TestConfiguration.json("{\"id\": \"one\"}")),
                Duration.ZERO);

        assertThatExceptionOfType(JsonException.class).isThrownBy(() -> configuration.use(settings));
    }

    private static SampleFlow published(long versionId, long publishedVersionId) {
        return SampleFlow.of(1, versionId).with("publishedVersionId", publishedVersionId);
    }

    private Optional<Long> versionForNewRuns(Instant time) {
        return current.flow(1).orElseThrow().versionForNewRuns(time).map(FlowVersion::number);
    }

    private void use(SampleFlow... flowVersions) throws JsonException {
        use(Duration.ZERO, flowVersions);
    }

    private void use(Duration clockDifference, SampleFlow... flowVersions) throws JsonException {
        current = configuration.use(TestConfiguration.settings(null, clockDifference, flowVersions), flowVersions);
    }
}
