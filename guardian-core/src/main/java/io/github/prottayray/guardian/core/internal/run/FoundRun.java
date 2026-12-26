package io.github.prottayray.guardian.core.internal.run;

import org.jspecify.annotations.Nullable;

/**
 * The run that a request belongs to.
 *
 * @param run the run itself, null when the client sent none
 * @param reference where the run is in the store, null when it is not there
 * @param problem why there is no run at all, for the log
 * @param isNothingSent whether the client sent nothing of the flow at all
 */
public record FoundRun(
        @Nullable Run run,
        @Nullable RunReference reference,
        @Nullable String problem,
        boolean isNothingSent) {

    public static FoundRun of(Run run) {
        return new FoundRun(run, null, null, false);
    }

    public static FoundRun of(RunReference reference) {
        return new FoundRun(null, reference, null, false);
    }

    public static FoundRun none(String problem) {
        return new FoundRun(null, null, problem, false);
    }

    /** The client sent nothing. The problem says it in the words of the place where a run should have been. */
    public static FoundRun nothingSent(String problem) {
        return new FoundRun(null, null, problem, true);
    }
}
