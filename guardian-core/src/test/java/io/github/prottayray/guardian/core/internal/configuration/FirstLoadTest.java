package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

// No test waits: time only passes when Guardian sleeps. All random numbers come from fixed seeds.
class FirstLoadTest {

    private static final int INSTANCES = 3_000;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Test
    void whenManyInstancesStartTogether_thenTheyDoNotComeBackTogether() {
        List<Long> retries = new ArrayList<>();
        for (int seed = 0; seed < INSTANCES; seed++) {
            List<Long> attempts = attemptsOf(new SplittableRandom(seed), TIMEOUT);
            retries.addAll(attempts.subList(1, attempts.size()));
        }

        Map<Long, Long> perTenthOfSecond =
                retries.stream().collect(Collectors.groupingBy(time -> time / 100, Collectors.counting()));
        // All of them retry for the first time within half a second. Without a random part, it would be one moment.
        assertThat(perTenthOfSecond.values()).allMatch(count -> count < INSTANCES / 4);
    }

    @Test
    void whenServerStaysBusy_thenStartTriesUntilShortlyBeforeTheLimitAndNeverAfterIt() {
        for (int seed = 0; seed < INSTANCES; seed++) {
            List<Long> attempts = attemptsOf(new SplittableRandom(seed), TIMEOUT);

            assertThat(attempts.get(1)).isBetween(250L, 750L);
            assertThat(attempts.get(attempts.size() - 1)).isBetween(27_500L, 30_000L);
        }
    }

    @Test
    void whenThereIsNoTimeForAnotherAttempt_thenThereIsOnlyOne() {
        assertThat(attemptsOf(new SplittableRandom(1), Duration.ZERO)).containsExactly(0L);
    }

    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenLoadingHasDefect_thenStartSaysSoLikeAnyOtherFailure(Runnable defect) {
        ConfigurationLoader loader =
                new ConfigurationLoader(new BusyServer(defect), List.of(), false, Set.of(), Clock.systemUTC());
        FirstLoad firstLoad = new FirstLoad(
                loader,
                new RefreshHistory(),
                new FailureReport(TIMEOUT),
                new Timing(Clock.systemUTC(), new SplittableRandom(1), Timing::newExecutor),
                Thread::sleep);

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> firstLoad.run(Duration.ZERO))
                .satisfies(failure -> assertThat(failure.getReason()).isEqualTo(Reason.DEFECT));
    }

    // In milliseconds after its start, when one instance asks a server that is always busy.
    private static List<Long> attemptsOf(RandomGenerator random, Duration timeout) {
        SleepingClock clock = new SleepingClock();
        List<Long> attempts = new ArrayList<>();
        ConfigurationLoader loader = new ConfigurationLoader(
                new BusyServer(() -> attempts.add(clock.millis())), List.of(), false, Set.of(), clock);
        Timing timing = new Timing(clock, random, Timing::newExecutor);
        FirstLoad firstLoad =
                new FirstLoad(loader, new RefreshHistory(), new FailureReport(TIMEOUT), timing, clock::sleep);

        assertThatExceptionOfType(ConfigurationLoadException.class).isThrownBy(() -> firstLoad.run(timeout));
        return attempts;
    }

    // Stands still until somebody sleeps.
    private static final class SleepingClock extends Clock {

        private long now;

        void sleep(long milliseconds) {
            now += milliseconds;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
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

    private record BusyServer(Runnable asked) implements ConfigurationDelivery {

        @Override
        public String serviceName() {
            return "booking-service";
        }

        @Override
        public Optional<DeliveredSettings> loadSettings(String completeSnapshotId) throws ConfigurationLoadException {
            asked.run();
            throw new ConfigurationLoadException(Reason.UNAVAILABLE, "guardian-server answered with status 429");
        }

        @Override
        public List<JsonObject> loadVersions(List<UUID> ids) {
            throw new IllegalStateException("There are no settings that name versions");
        }

        @Override
        public void disconnect() {}
    }
}
