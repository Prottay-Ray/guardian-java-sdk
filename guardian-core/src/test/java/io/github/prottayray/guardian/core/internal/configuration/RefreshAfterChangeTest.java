package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.Connections;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** When an instance asks after a change, and while a version waits. All random numbers come from fixed seeds. */
class RefreshAfterChangeTest {

    private static final Duration INTERVAL = Duration.ofSeconds(30);
    private static final Duration FIVE_MINUTES = Duration.ofMinutes(5);
    private static final int NOT_MODIFIED = 304;

    private final ManualExecutor executor = new ManualExecutor();
    private final List<Instant> refreshes = new ArrayList<>();
    private boolean isReportTaken = true;
    private FakeGuardianServer server;
    private ConfigurationRefresher refresher;

    @BeforeEach
    void startWithOneVersion() throws IOException, ConfigurationLoadException {
        server = FakeGuardianServer.start();
        server.publish(SampleFlow.of(1, 10));
        start(1);
        // The first refresh comes after 10 seconds at most, and finds nothing new.
        executor.pass(Duration.ofSeconds(10));
        refreshes.clear();
    }

    @AfterEach
    void stop() {
        refresher.close();
        server.close();
        executor.shutdownNow();
    }

    private void start(int seed) throws ConfigurationLoadException {
        refresher = new ConfigurationRefresher(
                Connections.clientOf(server),
                List.of(),
                new RefreshSettings(INTERVAL, Duration.ZERO, true, false, Set.of()),
                new Timing(executor.clock(), new SplittableRandom(seed), () -> executor));
        refresher.afterRefresh(configuration -> {
            refreshes.add(executor.clock().instant());
            return isReportTaken;
        });
        refresher.start();
    }

    @Test
    void whenNothingWaits_thenInstanceOnlyAsksAtTheUsualTimes() {
        executor.pass(FIVE_MINUTES);

        assertThat(refreshes).hasSizeBetween(9, 13);
        assertThat(pauses()).allMatch(pause -> pause.toSeconds() >= 24);
    }

    @Test
    void whenModeChanges_thenItIsConfirmedWithinOneSecondAndOnlyOnce() {
        server.publish(SampleFlow.of(1, 10).with("enforcementMode", "\"MONITOR\""));

        passUntilNextRefresh();
        int before = server.requests().size();
        executor.pass(Duration.ofSeconds(20));

        assertThat(refreshes).hasSize(2);
        assertThat(pauses().get(0)).isLessThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(server.requests().subList(before, server.requests().size()))
                .singleElement()
                .extracting(FakeGuardianServer.Request::status)
                .isEqualTo(NOT_MODIFIED);
    }

    @Test
    void whenFlowIsSwitchedOffAndOnAgain_thenBothAreConfirmed() {
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(2));
        assertThat(refreshes).hasSize(2);

        server.publish(SampleFlow.of(1, 10));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(2));

        assertThat(refreshes).hasSize(4);
    }

    @Test
    void whenVersionStarts_thenInstanceUsesItWithinFiveSecondsAndConfirmsIt() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(7));
        assertThat(versionForNewRuns()).contains(10L);
        refreshes.clear();

        server.publish(started());
        executor.pass(Duration.ofSeconds(5));
        assertThat(versionForNewRuns()).contains(11L);

        executor.pass(Duration.ofSeconds(1));
        int confirmed = refreshes.size();
        assertThat(lastStatus()).isEqualTo(NOT_MODIFIED);
        executor.pass(Duration.ofSeconds(10));
        assertThat(refreshes).as("only the usual one can still come").hasSizeLessThanOrEqualTo(confirmed + 1);
    }

    @Test
    void whenVersionWaitsForLong_thenInstanceAsksAsUsualAfterFiveMinutes() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(1));
        refreshes.clear();

        executor.pass(Duration.ofMinutes(4));
        // Every 4 seconds, and at the usual times.
        assertThat(refreshes).hasSizeBetween(55, 75);
        assertThat(pauses()).allMatch(pause -> pause.compareTo(Duration.ofSeconds(5)) <= 0);

        executor.pass(Duration.ofMinutes(1));
        refreshes.clear();
        executor.pass(FIVE_MINUTES);
        assertThat(refreshes).hasSizeBetween(9, 13);
    }

    @Test
    void whenPublicationIsCancelled_thenInstanceAsksAsUsualAndSameVersionCanWaitAgain() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofMinutes(4));

        server.publish(SampleFlow.of(1, 10));
        // Notices and confirms it.
        executor.pass(Duration.ofSeconds(6));
        refreshes.clear();
        executor.pass(FIVE_MINUTES);
        assertThat(refreshes).hasSizeBetween(9, 13);

        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(1));
        refreshes.clear();
        executor.pass(Duration.ofMinutes(4));
        assertThat(refreshes).hasSizeGreaterThan(50);
    }

    @Test
    void whenAnotherFlowChangesWhileVersionWaits_thenTheFiveMinutesDoNotBeginAgain() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofMinutes(4));

        SampleFlow[] waiting = waiting(11);
        server.publish(waiting[0], waiting[1], SampleFlow.of(2, 20));
        executor.pass(Duration.ofSeconds(70));
        refreshes.clear();

        executor.pass(FIVE_MINUTES);
        assertThat(refreshes).hasSizeBetween(9, 13);
    }

    @Test
    void whenNewerVersionWaitsInstead_thenTheFiveMinutesBeginAgain() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(FIVE_MINUTES);

        server.publish(waiting(12));
        passUntilNextRefresh();
        refreshes.clear();
        executor.pass(Duration.ofMinutes(4));

        assertThat(refreshes).hasSizeGreaterThan(50);
    }

    @Test
    void whenVersionCannotBeUsedHere_thenInstanceDoesNotAskMoreOften() {
        SampleFlow[] unusable = waiting(11);
        unusable[0] = unusable[0].with("requires", "[\"SOMETHING_NEW\"]");
        server.publish(unusable);
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(1));
        assertThat(refreshes).as("with the confirmation").hasSize(2);
        refreshes.clear();

        executor.pass(FIVE_MINUTES);

        assertThat(refreshes).hasSizeBetween(9, 13);
    }

    /** guardian-server does not start such a version, because this application has no Redis. */
    @Test
    void whenVersionNeedsMissingRedis_thenInstanceDoesNotAskMoreOften() {
        SampleFlow version = FlowBuilder.flow(1)
                .stage("book", "storagePolicy", "SERVER")
                .stage("pay")
                .version(11, 10)
                .waiting(11)
                .build();
        server.publish(version, SampleFlow.of(1, 10));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(1));
        refreshes.clear();

        executor.pass(FIVE_MINUTES);

        assertThat(refreshes).hasSizeBetween(9, 13);
    }

    @Test
    void whenServerIsOverloadedWhileVersionWaits_thenInstanceAsksOnlyAtTheUsualTimesUntilItAnswers() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(10));
        List<Instant> refused = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 4; i++) {
            server.answerNext(exchange -> {
                refused.add(executor.clock().instant());
                byte[] body = "{\"code\": \"SERVER_BUSY\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(429, body.length);
                exchange.getResponseBody().write(body);
            });
        }
        refreshes.clear();

        executor.pass(Duration.ofSeconds(100));

        assertThat(refused).hasSize(4);
        assertThat(pauses(refused.subList(1, 4))).allMatch(pause -> pause.toSeconds() >= 24);
        executor.pass(Duration.ofSeconds(60));
        assertThat(refreshes).as("after the first answer").hasSizeGreaterThan(8);
    }

    @Test
    void whenServerIsAwayWhileVersionWaits_thenInstanceAsksOnlyAtTheUsualTimes() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        executor.pass(Duration.ofSeconds(10));
        server.close();
        long before = attempts();

        executor.pass(Duration.ofMinutes(2));

        // One quick attempt was already planned.
        assertThat(attempts() - before).isBetween(4L, 6L);
    }

    @Test
    void whenServerDoesNotTakeTheReport_thenInstanceDoesNotAskMoreOften() {
        isReportTaken = false;
        server.publish(waiting(11));

        executor.pass(FIVE_MINUTES);

        assertThat(refreshes).hasSizeBetween(9, 13);
        assertThat(lastStatus()).as("still confirmed by the usual refresh").isEqualTo(NOT_MODIFIED);
    }

    /** Requests of runs that started elsewhere cause refreshes too. Each of them must not lead to more and more. */
    @Test
    void whenOtherReasonsForRefreshComeTogether_thenThereIsStillOnlyOneRowOfThem() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        for (int i = 0; i < 20; i++) {
            refresher.versionStartedElsewhere("settings " + i);
        }
        executor.pass(Duration.ofSeconds(10));
        refreshes.clear();

        executor.pass(Duration.ofMinutes(1));

        assertThat(refreshes).hasSizeBetween(12, 23);
    }

    @Test
    void whenManyInstancesWaitForTheSameVersion_thenTheyNeverAskTogether() throws Exception {
        Configuration waiting = waitingConfiguration();
        Instant start = executor.clock().instant();
        int instances = 200;
        // All of them see the version at the same moment, which is the worst case.
        long[] perTenthOfSecond = new long[600];
        IntStream.range(0, instances).forEach(seed -> {
            QuickRefreshes refreshes = new QuickRefreshes(false, new SplittableRandom(seed));
            Instant now = start;
            while (now.isBefore(start.plusSeconds(60))) {
                now = now.plus(refreshes.pauseAfter(waiting, false, now).orElseThrow());
                if (now.isBefore(start.plusSeconds(60))) {
                    perTenthOfSecond[(int) (Duration.between(start, now).toMillis() / 100)]++;
                }
            }
        });

        assertThat(IntStream.range(0, 60).mapToLong(second -> sum(perTenthOfSecond, second)))
                .as("requests in a second")
                .allMatch(count -> count <= 130);
        assertThat(IntStream.range(20, 60).mapToLong(second -> sum(perTenthOfSecond, second)))
                .as("requests in a second, once they are spread")
                .allMatch(count -> count <= 85);
    }

    private static long sum(long[] perTenthOfSecond, int second) {
        return IntStream.range(second * 10, second * 10 + 10)
                .mapToLong(index -> perTenthOfSecond[index])
                .sum();
    }

    private Configuration waitingConfiguration() {
        server.publish(waiting(11));
        passUntilNextRefresh();
        return refresher.current().orElseThrow();
    }

    private void passUntilNextRefresh() {
        int before = refreshes.size();
        for (int i = 0; i < 300 && refreshes.size() == before; i++) {
            executor.pass(Duration.ofMillis(100));
        }
        assertThat(refreshes).hasSizeGreaterThan(before);
    }

    private long attempts() {
        RefreshHistory history = refresher.history();
        long failures = Arrays.stream(ConfigurationLoadException.Reason.values())
                .mapToLong(history::failures)
                .sum();
        return history.successes() + failures;
    }

    private int lastStatus() {
        List<FakeGuardianServer.Request> requests = server.requests();
        return requests.get(requests.size() - 1).status();
    }

    private List<Duration> pauses() {
        return pauses(refreshes);
    }

    private static List<Duration> pauses(List<Instant> times) {
        return IntStream.range(1, times.size())
                .mapToObj(index -> Duration.between(times.get(index - 1), times.get(index)))
                .toList();
    }

    private Optional<Long> versionForNewRuns() {
        return refresher
                .current()
                .flatMap(configuration -> configuration.flow(1))
                .flatMap(Flow::versionForNewRuns)
                .map(FlowVersion::number);
    }

    private static SampleFlow[] waiting(long next) {
        return new SampleFlow[] {
            SampleFlow.of(1, next).with("publishedVersionId", 10L).with("nextVersionId", next), SampleFlow.of(1, 10)
        };
    }

    private static SampleFlow[] started() {
        return new SampleFlow[] {SampleFlow.of(1, 11).with("previousVersionId", 10L), SampleFlow.of(1, 10)};
    }
}
