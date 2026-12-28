package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion.Effect;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfigurationCompilerTest {

    private static final String CREATE_BOOKING = "11111111-1111-1111-1111-111111111111";
    private static final String PAY = "22222222-2222-2222-2222-222222222222";
    private static final String BROKEN = "\"request.path = '/bookings'\"";

    private final TestConfiguration configuration = new TestConfiguration();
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

        assertThat(versionForNewRuns()).contains(10L);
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

        assertThat(versionForNewRuns()).contains(10L);
    }

    @Test
    void whenOnlyVersionIsBroken_thenOtherFlowsAndSettingsStillApply() throws JsonException {
        use(SampleFlow.of(1, 10), SampleFlow.of(2, 20));
        use(
                SampleFlow.of(1, 11).with("requestMatcher", BROKEN),
                SampleFlow.of(2, 20).with("enabled", "false").with("enforcementMode", "\"MONITOR\""));

        assertThat(versionForNewRuns()).isEmpty();
        Flow other = current.flow(2).orElseThrow();
        assertThat(other.enabled()).isFalse();
        assertThat(other.enforcementMode()).isEqualTo(EnforcementMode.MONITOR);
        assertThat(other.versionForNewRuns()).isPresent();
    }

    @Test
    void whenVersionNeedsUnknownRule_thenItIsNotUsedAndTheProblemNamesTheRule() throws JsonException {
        use(published(10, 10));
        use(
                published(10, 11),
                published(11, 11).with("requires", "[\"SOMETHING_NEW\"]").with("contextPropagationEnabled", "\"new\""));

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(current.unusableVersions()).singleElement().satisfies(unusable -> {
            assertThat(unusable.problem().kind()).isEqualTo(VersionProblem.Kind.RULE_UNKNOWN);
            assertThat(unusable.problem().text()).contains("[SOMETHING_NEW]").contains("Update the SDK");
        });
    }

    @Test
    void whenNoOlderVersionWasUsedYet_thenNewRunsStartWithTheNewestOlderOne() throws JsonException {
        use(newer(12), newer(11), published(10, 12), published(9, 12), published(13, 12));

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(effects()).containsExactly(Effect.OLDER_VERSION, Effect.RUNS_IN_PROGRESS);
        assertThat(current.flow(1).orElseThrow().uncheckableStages()).isEmpty();
    }

    @Test
    void whenPublishedVersionCannotBeUsedAndAnotherOneWaits_thenAnOlderOneGoesOn() throws JsonException {
        use(published(12, 11).with("nextVersionId", 12), newer(11).with("publishedVersionId", 11), published(10, 11));

        assertThat(versionForNewRuns()).as("never the one that waits").contains(10L);
        assertThat(effects()).containsExactly(Effect.OLDER_VERSION);
    }

    // For example after going back to version 10, which waits because a new instance does not have it yet.
    @Test
    void whenOnlyTheWaitingVersionCouldBeUsed_thenNoRunStarts() throws JsonException {
        use(newer(12).with("nextVersionId", 10), published(10, 12));

        assertThat(versionForNewRuns()).isEmpty();
        assertThat(effects()).containsExactly(Effect.UNAVAILABLE);
    }

    @Test
    void whenNoVersionCanBeUsed_thenItsStagesAreKnown() throws JsonException {
        use(newer(12).with("toStageKey", "5"));

        assertThat(versionForNewRuns()).isEmpty();
        assertThat(effects()).containsExactly(Effect.UNAVAILABLE);
        assertThat(current.flow(1).orElseThrow().uncheckableStages())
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

    private Flow flow() {
        return current.flow(1).orElseThrow();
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

    // Null would mean that the stage keeps every value.
    @Test
    void whenContextKeysAreMissing_thenVersionCannotBeUsed() throws JsonException {
        use(new SampleFlow(SampleFlow.of(1, 10).json().replaceFirst("\"contextKeys\"", "\"contextWhitelist\"")));

        assertThat(versionForNewRuns()).isEmpty();
        assertThat(current.unusableVersions())
                .singleElement()
                .satisfies(unusable -> assertThat(unusable.problem())
                        .isEqualTo(new VersionProblem(VersionProblem.Kind.VERSION_INVALID, "contextKeys is missing")));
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
        assertThat(versionForNewRuns()).isEmpty();
        return current.unusableVersions().get(0).problem().text();
    }

    @Test
    void whenConnectorLeadsNowhere_thenVersionCannotBeUsed() throws JsonException {
        use(SampleFlow.of(1, 10).with("toStageKey", "\"3\""));

        assertThat(current.unusableVersions()).hasSize(1);
    }

    @Test
    void whenVersionWaits_thenNewRunsUseThePublishedOneUntilItStarts() throws JsonException {
        use(published(11, 10).with("nextVersionId", 11), published(10, 10));
        assertThat(versionForNewRuns()).contains(10L);
        assertThat(flow().version(SampleFlow.id(11))).isPresent();

        use(published(11, 11).with("previousVersionId", 10), published(10, 11));
        assertThat(versionForNewRuns()).contains(11L);
    }

    @Test
    void whenPublicationIsCancelled_thenNothingHasChanged() throws JsonException {
        use(published(11, 10).with("nextVersionId", 11), published(10, 10));
        use(published(10, 10));

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(flow().version(SampleFlow.id(11))).isEmpty();
    }

    @Test
    void whenFirstVersionWaits_thenFlowHasNotStarted() throws JsonException {
        use(SampleFlow.of(1, 10).with("publishedVersionId", "null").with("nextVersionId", 10));

        assertThat(flow().hasStarted()).isFalse();
        assertThat(versionForNewRuns()).isEmpty();
        assertThat(flow().version(SampleFlow.id(10))).isPresent();
    }

    // New runs go on as before, so this must not look like a flow without protection.
    @Test
    void whenWaitingVersionCannotBeUsed_thenItOnlyWaits() throws JsonException {
        use(newer(12).with("publishedVersionId", 10).with("nextVersionId", 12), published(10, 10));

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(effects()).containsExactly(Effect.WAITING);
    }

    // Null would mean that the flow does not run, so nothing would be checked.
    @Test
    void whenPublishedVersionIsMissingInTheAnswer_thenSettingCannotBeRead() throws JsonException {
        SampleFlow flow = SampleFlow.of(1, 10);
        use(new SampleFlow(flow.json().replace("\"publishedVersionId\"", "\"published\"")));

        assertThat(current.unreadableSettings())
                .singleElement()
                .satisfies(setting -> assertThat(setting.problem()).isEqualTo("publishedVersionId is missing"));
    }

    @Test
    void whenPublishedVersionDoesNotUseThisService_thenNoRunsStartHere() throws JsonException {
        use(published(10, 10));
        use(published(10, 11).with("previousVersionId", 10));

        assertThat(versionForNewRuns()).isEmpty();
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

    private Optional<Long> versionForNewRuns() {
        return current.flow(1).orElseThrow().versionForNewRuns().map(FlowVersion::number);
    }

    private void use(SampleFlow... flowVersions) throws JsonException {
        current = configuration.use(TestConfiguration.settings(null, flowVersions), flowVersions);
    }
}
