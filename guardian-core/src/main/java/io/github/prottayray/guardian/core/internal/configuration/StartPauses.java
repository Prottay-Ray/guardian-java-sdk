package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * How long one start waits between its attempts to load the configuration. Each pause is between half and one and a half
 * times the usual one, so that instances that started together do not come back together.
 */
final class StartPauses {

    private static final long FIRST_MS = 500;
    private static final long LONGEST_USUAL_MS = 5_000;

    private final RandomGenerator random;
    private long usualMs = FIRST_MS;

    StartPauses(RandomGenerator random) {
        this.random = random;
    }

    /** The next pause. Empty when not even the shortest one ends in the time that is left. */
    Optional<Duration> next(Duration timeLeft) {
        long shortestMs = usualMs / 2;
        long longestMs = Math.min(usualMs + shortestMs, timeLeft.toMillis());
        usualMs = Math.min(usualMs * 2, LONGEST_USUAL_MS);
        return longestMs < shortestMs
                ? Optional.empty()
                : Optional.of(Duration.ofMillis(random.nextLong(shortestMs, longestMs + 1)));
    }
}
