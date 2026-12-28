package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/*
 * run: null when the client sent none
 * reference: where the run is in the store, null when it is not there
 * problem: why there is no run at all, for the log
 * isNothingSent: whether the client sent nothing of the flow at all
 */
public record FoundRun(
        @Nullable Run run,
        @Nullable RunReference reference,
        @Nullable Instant startedAt,
        @Nullable String problem,
        boolean isNothingSent) {

    public static FoundRun of(Run run) {
        return new FoundRun(run, null, run.startedAt(), null, false);
    }

    public static FoundRun of(RunReference reference, Instant startedAt) {
        return new FoundRun(null, reference, startedAt, null, false);
    }

    public static FoundRun none(String problem) {
        return new FoundRun(null, null, null, problem, false);
    }

    // The problem says it in the words of the place where a run should have been.
    public static FoundRun nothingSent(String problem) {
        return new FoundRun(null, null, null, problem, true);
    }

    public @Nullable UUID flowVersionId() {
        if (run != null) {
            return run.flowVersionId();
        }
        return reference == null ? null : reference.flowVersionId();
    }
}
