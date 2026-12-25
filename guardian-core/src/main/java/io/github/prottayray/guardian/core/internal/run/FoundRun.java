package io.github.prottayray.guardian.core.internal.run;

import org.jspecify.annotations.Nullable;

/**
 * The run that a request belongs to.
 *
 * @param run null when there is none
 * @param problem why there is none, for the log
 */
public record FoundRun(@Nullable Run run, @Nullable String problem) {

    public static FoundRun of(Run run) {
        return new FoundRun(run, null);
    }

    public static FoundRun none(String problem) {
        return new FoundRun(null, problem);
    }
}
