package io.github.prottayray.guardian.core.internal.configuration;

import java.util.UUID;

// For example because an expression does not compile. The mode of the flow decides what the effect means for a request.
public record UnusableVersion(
        long flowId,
        String flowName,
        boolean enabled,
        EnforcementMode enforcementMode,
        UUID versionId,
        long versionNumber,
        VersionProblem problem,
        Effect effect) {

    public enum Effect {
        // It waits for this instance, so nothing changes for requests until somebody starts it anyway.
        WAITING,
        // New runs go on with an older version.
        OLDER_VERSION,
        // No older one can be used either. ENFORCE refuses all requests that are a stage.
        UNAVAILABLE,
        // The same, but for at least one stage nobody knows which requests it is, so they pass.
        UNPROTECTED,
        // New runs do not need it. Only a run that already has it cannot be checked.
        RUNS_IN_PROGRESS
    }
}
