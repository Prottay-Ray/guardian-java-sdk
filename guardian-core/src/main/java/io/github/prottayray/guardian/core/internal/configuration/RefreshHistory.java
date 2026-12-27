package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** How loading the configuration went so far. One thread writes it, and all others can read. */
public final class RefreshHistory {

    private final AtomicLong successes = new AtomicLong();
    private final Map<Reason, Long> failures = new ConcurrentHashMap<>();
    private volatile Optional<Instant> upToDateAt = Optional.empty();
    private volatile Instant askedAt = Instant.MIN;
    private volatile Optional<Reason> lastFailure = Optional.empty();

    /**
     * A refresh has ended well.
     *
     * @param begin when it began. guardian-server answered later, so this instance knows everything from before
     */
    void succeeded(Instant begin, Instant now) {
        askedAt = begin;
        successes.incrementAndGet();
        upToDateAt = Optional.of(now);
        lastFailure = Optional.empty();
    }

    void failed(Reason reason) {
        failures.merge(reason, 1L, Long::sum);
        lastFailure = Optional.of(reason);
    }

    void startedFromSaved(Instant savedAt) {
        upToDateAt = Optional.of(savedAt);
    }

    public long successes() {
        return successes.get();
    }

    public long failures(Reason reason) {
        return failures.getOrDefault(reason, 0L);
    }

    /**
     * When the configuration was up to date for the last time. When the application started with a saved one, this is
     * when it was saved. Empty when there is none.
     */
    public Optional<Instant> upToDateAt() {
        return upToDateAt;
    }

    /** When the last refresh that ended well began. {@link Instant#MIN} when there is none. */
    Instant askedAt() {
        return askedAt;
    }

    /** Why the last refresh failed. Empty when it did not. */
    public Optional<Reason> lastFailure() {
        return lastFailure;
    }
}
