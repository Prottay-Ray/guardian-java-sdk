package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.run.Run;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * What a stage changes in Redis.
 *
 * @param sentRun the run before the stage when it came from the cookie
 * @param revision the revision of the run before the stage when it came from Redis, or empty
 * @param next the run after the stage, null when it has ended
 * @param olderStatesCanReturn whether old cookies could move the run to Redis again
 */
record RunChange(
        @Nullable Run sentRun, String revision, @Nullable Run next, boolean olderStatesCanReturn) {

    private static final String NONE = "";

    /** The arguments of the script for saving, without the owner. */
    List<String> arguments(Function<Run, String> seal) {
        List<String> arguments = new ArrayList<>();
        arguments.add(revision);
        arguments.add(sentRun == null ? NONE : Long.toString(sentRun.visit()));
        if (next != null && next.isServerSide()) {
            arguments.add(Long.toString(revision.isEmpty() ? 1 : Long.parseLong(revision) + 1));
            arguments.add(seal.apply(next));
            arguments.add(toRedisTime(next.expiresAt()));
        } else {
            arguments.addAll(List.of(NONE, NONE, NONE));
        }
        if (next != null && olderStatesCanReturn) {
            arguments.add(Long.toString(next.visit()));
            arguments.add(toRedisTime(markerNeededUntil(next)));
        } else if (sentRun != null && olderStatesCanReturn) {
            // The run ends here, as if it had moved to Redis and expired at once.
            arguments.add(Long.toString(sentRun.visit() + 1));
            arguments.add(toRedisTime(Objects.requireNonNull(sentRun.clientStayEndsAt())));
        } else {
            arguments.addAll(List.of(NONE, NONE));
        }
        return arguments;
    }

    /** Until no cookie from before or after this moment can be used any more. */
    private Instant markerNeededUntil(Run after) {
        Instant end = after.clientStayEndsAt() == null ? after.expiresAt() : after.clientStayEndsAt();
        Instant earlierStay = sentRun == null ? null : sentRun.clientStayEndsAt();
        return earlierStay != null && earlierStay.isAfter(end) ? earlierStay : end;
    }

    private static String toRedisTime(Instant time) {
        return Long.toString(time.plus(Run.CLOCK_TOLERANCE).toEpochMilli());
    }
}
