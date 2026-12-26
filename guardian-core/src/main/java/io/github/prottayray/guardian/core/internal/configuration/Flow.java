package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A flow with its current setting and every version that a run can have.
 *
 * @param versions all versions that can be used, by their ID
 * @param matchers the request matchers of this service in all of these versions, each of them once
 */
public record Flow(
        long id,
        String name,
        boolean enabled,
        EnforcementMode enforcementMode,
        Map<Long, FlowVersion> versions,
        VersionsForNewRuns versionsForNewRuns,
        List<Expression> matchers) {

    /** The version of a run that is in progress. Empty when it is not loaded yet or cannot be used. */
    public Optional<FlowVersion> version(long versionId) {
        return Optional.ofNullable(versions.get(versionId));
    }

    /** Names of the stages of this service that need server-side storage, in any version. */
    public List<String> stagesWithServerSideStorage() {
        return versions.values().stream()
                .flatMap(version -> version.stagesWithServerSideStorage().stream())
                .map(Stage::name)
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * The version for a run that starts now. Empty when the flow is not in effect yet, when its version no longer
     * involves this service, or when no version of it can be used.
     */
    public Optional<FlowVersion> versionForNewRuns(Instant now) {
        return versionsForNewRuns.at(now);
    }
}
