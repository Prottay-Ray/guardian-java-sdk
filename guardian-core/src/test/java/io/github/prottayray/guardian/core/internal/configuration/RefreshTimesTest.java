package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** All random numbers come from fixed seeds, so every run has the same result. */
class RefreshTimesTest {

    private static final int INSTANCES = 3_000;
    private static final Duration INTERVAL = Duration.ofSeconds(30);
    private static final long HOUR_MS = Duration.ofHours(1).toMillis();

    private final List<RefreshTimes> instances = IntStream.range(0, INSTANCES)
            .mapToObj(seed -> RefreshTimes.of(INTERVAL, new SplittableRandom(seed)))
            .toList();

    @Test
    void whenInstanceStarts_thenItRefreshesWithinTenSecondsAndThenAtLeastEveryInterval() {
        assertThat(instances).allSatisfy(times -> {
            assertThat(times.first()).isBetween(Duration.ZERO, Duration.ofSeconds(10));
            assertThat(times.pause()).isBetween(Duration.ofSeconds(24), INTERVAL);
        });
    }

    @Test
    void whenManyInstancesStartTogether_thenTheyNeverAskTogether() {
        // The first refreshes take 10 seconds, so 300 come in a second.
        assertThat(mostInOneSecond()).isLessThan(400);
    }

    @Test
    void whenServerAnswersAllInstancesAtTheSameMoment_thenTheirNextRefreshesAreSpread() {
        long most = instances.stream()
                .collect(Collectors.groupingBy(times -> times.pause().toSeconds(), Collectors.counting()))
                .values()
                .stream()
                .mapToLong(Long::longValue)
                .max()
                .orElseThrow();

        // Their pauses differ by up to 6 seconds, so 500 come in a second.
        assertThat(most).isLessThan(600);
    }

    private long mostInOneSecond() {
        Map<Long, Long> perSecond = instances.stream()
                .flatMapToLong(times -> LongStream.iterate(
                        times.first().toMillis(),
                        time -> time < HOUR_MS,
                        time -> time + times.pause().toMillis()))
                .boxed()
                .collect(Collectors.groupingBy(time -> time / 1_000, Collectors.counting()));
        return perSecond.values().stream().mapToLong(Long::longValue).max().orElseThrow();
    }
}
