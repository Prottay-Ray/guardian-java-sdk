package io.github.prottayray.guardian.core.internal.state;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

class InstanceReporterTest {

    private static final int LARGEST_BODY = 64 * 1024;

    private final Logger log = (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian");
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final List<String> received = new ArrayList<>();
    private int attempts;
    private final MovingClock clock = new MovingClock();
    private Optional<List<HandledRequests>> handlers = Optional.empty();
    private boolean isUnderstood = true;
    private Optional<Reason> failure = Optional.empty();
    private InstanceReporter reporter = newReporter("REDIS");
    private TestConfiguration configuration =
            new TestConfiguration(flow(1).stage("book").stage("pay").build());

    @BeforeEach
    void listenToLog() {
        lines.start();
        log.addAppender(lines);
    }

    @AfterEach
    void restoreLog() {
        log.detachAppender(lines);
    }

    // The server tests against the same file.
    @Test
    void whenStateIsWritten_thenItIsAsInTheExamplesOfTheContract() throws IOException, JsonException {
        for (Object example : list(examples().get("instanceStates"))) {
            Map<?, ?> request = (Map<?, ?>) ((Map<?, ?>) example).get("request");
            List<InstanceState.Version> versions = list(request.get("versions")).stream()
                    .map(Map.class::cast)
                    .map(version -> new InstanceState.Version(
                            UUID.fromString((String) version.get("flowVersionId")),
                            (String) version.get("problem"),
                            (Boolean) version.get("usesOlderVersion"),
                            Boolean.TRUE.equals(version.get("monitoredByService")),
                            texts(version.get("unhandledStageKeys")),
                            texts(version.get("matchedStageKeys"))))
                    .toList();

            String json = InstanceState.of((String) request.get("serverSideStorage"), versions)
                    .toJson();

            assertThat(read(json)).isEqualTo(request);
        }
    }

    @Test
    void whenNothingChanges_thenReportIsOnlySentEveryFiveMinutes() {
        report();
        clock.pass(Duration.ofMinutes(4));
        report();
        assertThat(received).hasSize(1);

        clock.pass(Duration.ofMinutes(1));
        report();
        assertThat(received).hasSize(2);

        configuration.publish(
                flow(1).stage("book").stage("pay").build(),
                flow(2).stage("other").build());
        report();
        assertThat(received).hasSize(3);
        assertThat(versions(received.get(2))).hasSize(2);
    }

    @Test
    void whenThereIsNoServerSideStorage_thenReportSaysSo() {
        reporter = newReporter(null);

        report();

        assertThat(read(received.get(0)).containsKey("serverSideStorage")).isTrue();
        assertThat(read(received.get(0)).get("serverSideStorage")).isNull();
    }

    @Test
    void whenStageHasItsFirstRequest_thenTheNextRefreshReportsItAndLaterRequestsWait() {
        report();
        request("pay");
        report();
        assertThat(received).hasSize(2);
        assertThat(matched()).containsExactly("2");

        request("pay");
        report();
        assertThat(received).as("a later request is no reason for a report").hasSize(2);

        clock.pass(Duration.ofMinutes(5));
        report();
        assertThat(matched()).containsExactly("2");

        clock.pass(Duration.ofMinutes(5));
        report();
        assertThat(matched()).isEmpty();
    }

    @Test
    void whenNewVersionHasTheSameStages_thenTheirRequestsAreNoReasonForAnotherReport() {
        request("book");
        request("pay");
        report();
        configuration.publish(flow(1).version(2, 2)
                .stage("book")
                .stage("pay")
                .stage("confirm")
                .build());
        report();
        assertThat(received).as("the version itself is new").hasSize(2);

        request("book");
        request("pay");
        report();
        assertThat(received).hasSize(2);

        request("confirm");
        report();
        assertThat(received).hasSize(3);
        assertThat(matched()).containsExactly("1", "2", "3");
    }

    // guardian-server forgets the last request of such a stage, so somebody waits for the next one.
    @Test
    void whenNewVersionChangesTheMatcherOfStage_thenItsFirstRequestIsReportedAtTheNextRefresh() {
        request("book");
        request("pay");
        report();
        configuration.publish(flow(1).version(2, 2)
                .stage("book")
                .stage("pay", "requestMatcher", "request.path == '/v2/pay'")
                .build());
        report();
        assertThat(received).as("the version itself is new").hasSize(2);

        request("book");
        report();
        assertThat(received).as("the matcher of this stage is the same").hasSize(2);

        requestThatFits("request.path == '/v2/pay'");
        report();
        assertThat(received).hasSize(3);
        assertThat(matched()).containsExactly("1", "2");

        requestThatFits("request.path == '/v2/pay'");
        report();
        assertThat(received).as("a later request is no reason for a report").hasSize(3);
    }

    @Test
    void whenReportsWithFirstRequestAreRefused_thenEachStageCausesOnlyOne() {
        isUnderstood = false;
        report();
        request("book");
        for (int refresh = 0; refresh < 5; refresh++) {
            report();
            request("book");
        }

        assertThat(attempts).isEqualTo(2);
    }

    @Test
    void whenReportsKeepFailing_thenTheyAreOnlySentEveryFiveMinutesAfterTheThird() {
        report();
        failure = Optional.of(Reason.UNAVAILABLE);
        request("book");
        for (int refresh = 0; refresh < 10; refresh++) {
            report();
        }
        assertThat(attempts).isEqualTo(1 + 3);

        clock.pass(Duration.ofMinutes(5));
        report();
        report();
        assertThat(attempts).isEqualTo(1 + 3 + 1);

        failure = Optional.empty();
        clock.pass(Duration.ofMinutes(5));
        report();
        assertThat(matched()).containsExactly("1");
        request("pay");
        report();
        assertThat(matched()).as("the next first request is quick again").containsExactly("2");
    }

    // One report has room for 600 stages with requests.
    @Test
    void whenMoreStagesHaveTheirFirstRequestThanFitInOneReport_thenTheNextOnesHaveTheOthers() {
        FlowBuilder many = flow(1);
        IntStream.range(0, 700).forEach(number -> many.stage("stage-" + number));
        configuration = new TestConfiguration(many.build());
        IntStream.range(0, 700).forEach(number -> request("stage-" + number));

        for (int refresh = 0; refresh < 5; refresh++) {
            report();
        }

        assertThat(received).hasSize(2);
        assertThat(matched()).hasSize(100);
    }

    @Test
    void whenReportDoesNotArrive_thenReporterSaysSoUntilOneDoes() {
        assertThat(reporter.report(current())).isTrue();
        clock.pass(Duration.ofMinutes(5));
        failure = Optional.of(Reason.UNAVAILABLE);
        for (int i = 0; i < 5; i++) {
            assertThat(reporter.report(current())).isFalse();
        }

        failure = Optional.empty();
        clock.pass(Duration.ofMinutes(5));

        assertThat(reporter.report(current())).isTrue();
        assertThat(reporter.report(current())).as("nothing to send").isTrue();
    }

    @Test
    void whenReportDoesNotArrive_thenItIsSentAgainWithAllStagesAndLoggedOnce() {
        stage("book").requestMatcher().matchMemory().remember();
        failure = Optional.of(Reason.UNREACHABLE);
        report();
        stage("pay").requestMatcher().matchMemory().remember();
        report();
        failure = Optional.empty();

        report();

        assertThat(versions(received.get(0)).get(0).get("matchedStageKeys")).isEqualTo(List.of("1", "2"));
        assertThat(messages()).singleElement().asString().contains("Flows work as before");
    }

    @Test
    void whenServerIsOnlyTooBusyForTheFirstReport_thenItIsSentAgainAndNothingIsLogged() {
        failure = Optional.of(Reason.UNAVAILABLE);
        report();
        failure = Optional.empty();

        report();

        assertThat(received).hasSize(1);
        assertThat(messages()).isEmpty();
    }

    @Test
    void whenServerStaysTooBusyForReports_thenItIsLoggedOnce() {
        failure = Optional.of(Reason.UNAVAILABLE);

        report();
        report();
        report();

        assertThat(messages()).singleElement().asString().contains("did not get the state");
    }

    @Test
    void whenServerDoesNotUnderstandReport_thenTheSameIsNotSentAgain() {
        isUnderstood = false;
        report();
        clock.pass(Duration.ofMinutes(6));
        report();
        report();

        assertThat(received).hasSize(1);
        assertThat(messages()).singleElement().asString().contains("does not understand");
    }

    @Test
    void whenHandlerIsMissingTwice_thenStageIsReportedAndLoggedOnce() {
        handlers = handlers("/book", "/payment");
        report();
        assertThat(unhandled()).isEmpty();

        report();
        report();
        assertThat(received).hasSize(2);
        assertThat(unhandled()).containsExactly("2");
        assertThat(messages())
                .singleElement()
                .asString()
                .contains("stage \"pay\"", "\"Flow 1\" (ID 1)", "request.path == '/pay'");

        handlers = handlers("/book", "/pay");
        report();
        assertThat(unhandled()).isEmpty();
    }

    @Test
    void whenManyStagesHaveNoHandler_thenLogNamesTheFirstAndCountsTheOthers() {
        FlowBuilder many = flow(1).stage("book");
        IntStream.range(0, 10).forEach(number -> many.stage("other-" + number));
        configuration = new TestConfiguration(many.build());
        handlers = handlers("/book");

        report();
        report();

        assertThat(unhandled()).hasSize(10);
        assertThat(messages()).hasSize(6).first().asString().contains("stage \"other-0\"");
        assertThat(messages()).last().asString().contains("fits 5 more stages");
    }

    @Test
    void whenHandlerIsRegisteredLater_thenNothingIsReported() {
        handlers = handlers("/book");
        report();
        handlers = handlers("/book", "/pay");
        report();
        handlers = handlers("/book");
        report();

        assertThat(unhandled()).isEmpty();
        assertThat(messages()).isEmpty();
    }

    @Test
    void whenHandlersAreUnknownOrStageWasDone_thenNothingIsReported() {
        report();
        report();
        assertThat(unhandled()).isEmpty();

        handlers = handlers("/book");
        reporter.stageDone(stage("pay"));
        report();
        report();

        assertThat(unhandled()).isEmpty();
        assertThat(messages()).isEmpty();
    }

    @Test
    void whenStageBelongsToAnotherService_thenItsHandlerIsNotMissed() {
        configuration = new TestConfiguration(flow(1).stage("book")
                .stage("pay", "serviceName", "payment-service")
                .build());
        handlers = handlers("/book");

        report();
        report();

        assertThat(unhandled()).isEmpty();
    }

    @Test
    void whenThereAreTooManyVersions_thenTheFirstOnesAreSentAndTheBodyIsAccepted() {
        List<String> keys = Collections.nCopies(20, new UUID(-1, -1).toString());
        List<InstanceState.Version> versions = IntStream.range(0, 300)
                .mapToObj(number -> new InstanceState.Version(
                        new UUID(-1, number),
                        number >= 50 ? null : "EXPRESSION_INVALID",
                        number >= 50 ? null : false,
                        true,
                        keys,
                        keys))
                .toList();

        InstanceState state = InstanceState.of("REDIS", versions);

        assertThat(state.versions()).hasSize(200);
        assertThat(state.versions().subList(0, 50)).allMatch(version -> version.problem() != null);
        assertThat(state.toJson().getBytes(StandardCharsets.UTF_8)).hasSizeLessThan(LARGEST_BODY);
    }

    // The order of guardian-server: it waits for what the report says about the first ones.
    @Test
    void whenThereAreManyVersions_thenWaitingAndPublishedOnesComeFirstAndThenTheNewest() {
        configuration.publish(
                flow(1).version(14, 13).waiting(14).stage("book").build().with("previousVersionId", 11),
                flow(1).version(13, 13).stage("book").build(),
                flow(1).version(12, 13).stage("book").build(),
                flow(1).version(11, 13).stage("book").build(),
                flow(2).version(23, 23).stage("pay").build(),
                flow(2).version(22, 23).stage("pay").build(),
                flow(3).version(30, 30).notStarted().stage("rate").build());

        report();

        assertThat(reportedIds()).containsExactly(ids(14, 30, 13, 23, 11, 22, 12));
    }

    @Test
    void whenThereAreMoreVersionsThanFitInReport_thenAnOldOneIsLeftOut() {
        configuration = new TestConfiguration(IntStream.range(0, 201)
                .mapToObj(number -> flow(1).version(1_000 - number, 999)
                        .waiting(1_000)
                        .stage("book")
                        .build())
                .toArray(SampleFlow[]::new));

        report();

        assertThat(reportedIds()).hasSize(200).startsWith(ids(1_000, 999)).doesNotContain(ids(800));
    }

    @Test
    void whenWaitingVersionCannotBeUsed_thenReportSaysWhy() {
        configuration.publishWithProblems(
                flow(1).version(11, 10).waiting(11).stage("book").build().with("requires", "[\"NEW\"]"),
                flow(1).version(10, 10).stage("book").build(),
                flow(2).version(20, 20).notStarted().stage("pay").build().with("requires", "[\"NEW\"]"));

        report();

        assertThat(versions(received.get(0)))
                .extracting(version -> version.get("problem"), version -> version.get("usesOlderVersion"))
                .containsExactly(tuple("RULE_UNKNOWN", true), tuple("RULE_UNKNOWN", false), tuple(null, null));
    }

    // Otherwise the version would start, although this instance does not know what the setting says.
    @Test
    void whenSettingWithWaitingVersionCannotBeRead_thenReportSaysItForBoth() {
        configuration.publish(flow(1).version(10, 10).stage("book").build());
        configuration.publishWithProblems(
                flow(1).version(11, 10).waiting(11).mode("STRICT").stage("book").build(),
                flow(1).version(10, 10).stage("book").build());

        report();

        assertThat(versions(received.get(0)))
                .extracting(version -> version.get("flowVersionId"), version -> version.get("problem"))
                .containsExactly(
                        tuple(SampleFlow.id(10).toString(), "SETTING_UNREADABLE"),
                        tuple(SampleFlow.id(11).toString(), "SETTING_UNREADABLE"));
    }

    private List<String> reportedIds() {
        return versions(received.get(0)).stream()
                .map(version -> (String) version.get("flowVersionId"))
                .toList();
    }

    private static String[] ids(int... versions) {
        return IntStream.of(versions)
                .mapToObj(version -> SampleFlow.id(version).toString())
                .toArray(String[]::new);
    }

    @Test
    void whenVersionCannotBeUsed_thenReportSaysWhetherAnOlderOneGoesOn() {
        configuration.publishWithProblems(
                flow(1).version(12, 12).stage("book").build().with("requires", "[\"NEW\"]"),
                flow(1).version(11, 12).stage("book").build(),
                flow(2).version(20, 20).stage("pay").build().with("requires", "[\"NEW\"]"));

        report();

        assertThat(versions(received.get(0)))
                .extracting(version -> version.get("problem"), version -> version.get("usesOlderVersion"))
                .containsExactly(tuple("RULE_UNKNOWN", true), tuple("RULE_UNKNOWN", false), tuple(null, null));
    }

    @Test
    void whenSettingCannotBeRead_thenReportNamesItsVersion() {
        configuration.publish(flow(1).version(10, 10).stage("book").build());
        configuration.publishWithProblems(
                flow(1).version(11, 11).mode("STRICT").stage("book").build(),
                flow(2).version(20, 20).mode("STRICT").stage("pay").build());

        report();

        assertThat(versions(received.get(0)))
                .extracting(
                        version -> version.get("flowVersionId"),
                        version -> version.get("problem"),
                        version -> version.get("usesOlderVersion"))
                .containsExactlyInAnyOrder(
                        tuple(SampleFlow.id(10).toString(), null, null),
                        tuple(SampleFlow.id(11).toString(), "SETTING_UNREADABLE", true),
                        tuple(SampleFlow.id(20).toString(), "SETTING_UNREADABLE", null));
    }

    @Test
    void whenServiceMonitorsFlow_thenEachOfItsVersionsSaysSo() {
        configuration = new TestConfiguration(Set.of(1L));
        configuration.publish(
                flow(1).mode("CONTEXT_ONLY").stage("book").build(),
                flow(2).stage("pay").build());

        report();

        assertThat(versions(received.get(0)))
                .extracting(version -> Boolean.TRUE.equals(version.get("monitoredByService")))
                .containsExactlyInAnyOrder(true, false);
    }

    private void request(String stage) {
        stage(stage).requestMatcher().matchMemory().remember();
    }

    private void requestThatFits(String matcher) {
        current()
                .flows()
                .get(0)
                .allMatchers()
                .filter(known -> matcher.equals(known.toString()))
                .forEach(known -> known.matchMemory().remember());
    }

    // The thread that reports also refreshes the flows.
    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenReportingHasDefect_thenItIsLoggedOnceAndTheNextReportArrives(Runnable defect) {
        AtomicInteger questions = new AtomicInteger();
        reporter = new InstanceReporter(
                this::receive,
                "REDIS",
                () -> {
                    if (questions.incrementAndGet() <= 2) {
                        defect.run();
                    }
                    return handlers;
                },
                clock);

        report();
        report();

        assertThat(received).isEmpty();
        assertThat(messages())
                .singleElement()
                .asString()
                .startsWith("Reporting the state of this instance failed unexpectedly");

        report();
        assertThat(received).hasSize(1);
    }

    private List<String> matched() {
        return texts(versions(received.get(received.size() - 1)).get(0).get("matchedStageKeys"));
    }

    private void report() {
        reporter.report(current());
    }

    private Configuration current() {
        return configuration.current().orElseThrow();
    }

    private Stage stage(String name) {
        return current().flows().get(0).versions().values().stream()
                .flatMap(version -> version.stages().stream())
                .filter(stage -> name.equals(stage.name()))
                .findFirst()
                .orElseThrow();
    }

    private InstanceReporter newReporter(String storage) {
        return new InstanceReporter(this::receive, storage, () -> handlers, clock);
    }

    private boolean receive(String json) throws ConfigurationLoadException {
        attempts++;
        if (failure.isPresent()) {
            throw new ConfigurationLoadException(failure.get(), "Nobody is there");
        }
        received.add(json);
        return isUnderstood;
    }

    private static Optional<List<HandledRequests>> handlers(String... paths) {
        return Optional.of(Arrays.stream(paths)
                .map(path -> HandledRequests.of(path, Set.of("POST")))
                .toList());
    }

    private List<String> messages() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<String> unhandled() {
        return texts(versions(received.get(received.size() - 1)).get(0).get("unhandledStageKeys"));
    }

    private static List<Map<?, ?>> versions(String json) {
        List<Map<?, ?>> versions = new ArrayList<>();
        list(read(json).get("versions")).forEach(version -> versions.add((Map<?, ?>) version));
        return versions;
    }

    private static Map<?, ?> examples() throws IOException, JsonException {
        try (InputStream file = InstanceReporterTest.class.getResourceAsStream("/delivery-examples.json")) {
            return (Map<?, ?>) JsonReader.read(file.readAllBytes());
        }
    }

    private static Map<?, ?> read(String json) {
        try {
            return (Map<?, ?>) JsonReader.read(json.getBytes(StandardCharsets.UTF_8));
        } catch (JsonException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static List<?> list(Object value) {
        return (List<?>) value;
    }

    private static List<String> texts(Object value) {
        return value == null
                ? List.of()
                : list(value).stream().map(String.class::cast).toList();
    }

    private static final class MovingClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void pass(Duration time) {
            now = now.plus(time);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
