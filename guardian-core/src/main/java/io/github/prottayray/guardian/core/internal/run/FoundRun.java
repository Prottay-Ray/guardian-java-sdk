package io.github.prottayray.guardian.core.internal.run;

import org.jspecify.annotations.Nullable;

/**
 * The run that a request belongs to.
 *
 * @param run the run itself, null when the cookie has none
 * @param reference where the run is in Redis, null when it is not there
 * @param problem why there is no run at all, for the log
 * @param isCookieMissing whether the browser sent no cookie of the flow
 */
public record FoundRun(
        @Nullable Run run,
        @Nullable RunReference reference,
        @Nullable String problem,
        boolean isCookieMissing) {

    public static FoundRun of(Run run) {
        return new FoundRun(run, null, null, false);
    }

    public static FoundRun of(RunReference reference) {
        return new FoundRun(null, reference, null, false);
    }

    public static FoundRun none(String problem) {
        return new FoundRun(null, null, problem, false);
    }

    public static FoundRun withoutCookie() {
        return new FoundRun(null, null, "the request has no cookie of this flow", true);
    }
}
