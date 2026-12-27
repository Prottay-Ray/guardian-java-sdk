package io.github.prottayray.guardian.core.internal.configuration;

import java.util.UUID;

/**
 * A delivered version that this SDK cannot use, for example because an expression does not compile.
 *
 * @param enabled whether the flow is switched on
 * @param enforcementMode the mode of the flow, which decides what the effect means for a request
 */
public record UnusableVersion(
        long flowId,
        String flowName,
        boolean enabled,
        EnforcementMode enforcementMode,
        UUID versionId,
        long versionNumber,
        VersionProblem problem,
        Effect effect) {

    /** What happens to requests because of it. */
    public enum Effect {
        /** It waits for this instance, so nothing changes for requests until somebody starts it anyway. */
        WAITING,
        /** New runs go on with an older version. */
        OLDER_VERSION,
        /** No older one can be used either. {@code ENFORCE} refuses all requests that are a stage. */
        UNAVAILABLE,
        /** The same, but for at least one stage nobody knows which requests it is, so they pass. */
        UNPROTECTED,
        /** New runs do not need it. Only a run that already has it cannot be checked. */
        RUNS_IN_PROGRESS
    }
}
