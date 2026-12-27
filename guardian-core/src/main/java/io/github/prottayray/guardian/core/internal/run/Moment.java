package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;

/**
 * When a request came, and what this instance knew then.
 *
 * @param now the time of this instance. For a run in the store, the time of the store counts instead
 * @param askedAt when this instance asked guardian-server for the settings that it uses. {@link Instant#MIN} when it does
 *     not know
 */
public record Moment(Instant now, Instant askedAt) {

    /**
     * Whether guardian-server would have named the version of a run that started then. A version exists before its first
     * run, so one that is not named has no stage in this service, or does not exist any more.
     */
    boolean knowsVersionsOf(Instant startedAt) {
        return startedAt.plus(Run.CLOCK_TOLERANCE).isBefore(askedAt);
    }
}
