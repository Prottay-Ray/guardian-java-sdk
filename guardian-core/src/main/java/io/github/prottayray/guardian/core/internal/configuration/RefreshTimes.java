package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * When one instance refreshes its configuration. Both times have a random part, so that instances that started together
 * do not ask together. The pause stays the same for an instance and differs between them, so they also drift apart again
 * after guardian-server answered many of them at the same moment.
 *
 * @param first how long after the start
 * @param pause between the end of a refresh and the next one
 */
record RefreshTimes(Duration first, Duration pause) {

    private static final double RANDOM_PART = 0.2;
    // The first refresh loads the older versions, so it does not wait for the whole interval.
    private static final long LONGEST_WAIT_FOR_OLDER_VERSIONS_MS = 10_000;

    static RefreshTimes of(Duration interval, RandomGenerator random) {
        long intervalMs = interval.toMillis();
        long pauseMs = intervalMs - (long) (intervalMs * RANDOM_PART * random.nextDouble());
        long firstMs = (long) (Math.min(pauseMs, LONGEST_WAIT_FOR_OLDER_VERSIONS_MS) * random.nextDouble());
        return new RefreshTimes(Duration.ofMillis(firstMs), Duration.ofMillis(pauseMs));
    }
}
