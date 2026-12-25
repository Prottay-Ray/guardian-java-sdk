package io.github.prottayray.guardian.core.internal.run;

import org.jspecify.annotations.Nullable;

/**
 * The run that a request belongs to.
 *
 * @param run null when there is none
 * @param problem why there is none, for the log
 * @param isCookieMissing whether the browser sent no cookie of the flow at all
 */
public record FoundRun(@Nullable Run run, @Nullable String problem, boolean isCookieMissing) {

    public static FoundRun of(Run run) {
        return new FoundRun(run, null, false);
    }

    public static FoundRun none(String problem) {
        return new FoundRun(null, problem, false);
    }

    public static FoundRun withoutCookie() {
        return new FoundRun(null, "the request has no cookie of this flow", true);
    }
}
