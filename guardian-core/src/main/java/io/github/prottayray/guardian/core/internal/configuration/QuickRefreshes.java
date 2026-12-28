package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Decides when to refresh before the usual time: right after a change, to confirm it, and more often while a version
 * waits, because it can start at any moment and somebody mostly watches. Decision 5 has the reasons for the times. Only
 * the thread that loads may use it.
 */
final class QuickRefreshes {

    // Never the same pause, because many instances can have the same reason at the same moment.
    private static final Duration LONGEST_PAUSE_TO_CONFIRM = Duration.ofSeconds(1);
    private static final Duration SHORTEST_PAUSE = Duration.ofSeconds(3);
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(5);
    // After this time, guardian-server looks less often too, and mostly somebody has to do something.
    private static final Duration LONGEST_TIME = Duration.ofMinutes(5);

    private final boolean hasServerSideStorage;
    private final RandomGenerator random;
    private Set<UUID> waiting = Set.of();
    private Instant since = Instant.MIN;

    QuickRefreshes(boolean hasServerSideStorage, RandomGenerator random) {
        this.hasServerSideStorage = hasServerSideStorage;
        this.random = random;
    }

    /**
     * How long to wait until the next refresh. Empty when the usual one is soon enough.
     *
     * @param hasToConfirm whether guardian-server does not know yet that this instance has the configuration
     */
    Optional<Duration> pauseAfter(Configuration configuration, boolean hasToConfirm, Instant now) {
        boolean isQuick = isQuick(configuration, now);
        if (hasToConfirm) {
            return Optional.of(between(Duration.ZERO, LONGEST_PAUSE_TO_CONFIRM));
        }
        return isQuick ? Optional.of(between(SHORTEST_PAUSE, LONGEST_PAUSE)) : Optional.empty();
    }

    private boolean isQuick(Configuration configuration, Instant now) {
        Set<UUID> usable = configuration.flows().stream()
                .filter(flow -> hasServerSideStorage
                        || flow.waitingStagesWithServerSideStorage().isEmpty())
                .flatMap(flow -> flow.versions().keySet().stream().filter(flow::isWaiting))
                .collect(Collectors.toSet());
        // A change to another flow does not make an old version new.
        if (!waiting.containsAll(usable)) {
            since = now;
        }
        waiting = usable;
        // Also when the clock was put back, because nobody knows then how long it was.
        return !usable.isEmpty() && !now.isBefore(since) && now.isBefore(since.plus(LONGEST_TIME));
    }

    private Duration between(Duration shortest, Duration longest) {
        return shortest.plusMillis((long) (longest.minus(shortest).toMillis() * random.nextDouble()));
    }
}
