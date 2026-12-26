package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A flow with its current setting and every version that a run can have.
 *
 * @param projectId changes when somebody moves the flow to another project
 * @param enforcementMode what counts here, also when only this application monitors the flow
 * @param monitoredByService whether the properties of this application say that it never enforces the flow
 * @param deliveredVersionIds every version that a run can have, whether this instance can use it or not
 * @param versions all versions that can be used, by their ID
 * @param unusableVersions the numbers of the versions that this instance has but cannot use, by their ID
 * @param matchers the request matchers of this service in all delivered versions, each of them once
 */
public record Flow(
        long id,
        long projectId,
        String name,
        boolean enabled,
        EnforcementMode enforcementMode,
        boolean monitoredByService,
        Set<UUID> deliveredVersionIds,
        Map<UUID, FlowVersion> versions,
        Map<UUID, Long> unusableVersions,
        VersionsForNewRuns versionsForNewRuns,
        List<Expression> matchers) {

    /** The version of a run that is in progress. Empty when it is not loaded yet or cannot be used. */
    public Optional<FlowVersion> version(UUID versionId) {
        return Optional.ofNullable(versions.get(versionId));
    }

    /** Whether guardian-server named this version. Then it is only not loaded yet, or cannot be used. */
    public boolean isDelivered(UUID versionId) {
        return deliveredVersionIds.contains(versionId);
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
        return Optional.ofNullable(versionsForNewRuns.at(now).version());
    }

    /**
     * The stages of the version that a run should have when it starts now, but that this instance cannot check, not even
     * with an older version. {@code ENFORCE} must not let their requests pass.
     */
    public List<UncheckableStage> uncheckableStages(Instant now) {
        return versionsForNewRuns.at(now).uncheckable();
    }

    /** Whether new runs can start although this instance cannot use the version that they should have. */
    public boolean hasOlderVersionFor(UUID versionId) {
        VersionForNewRuns after = versionsForNewRuns.after();
        VersionForNewRuns needed = after.ids().contains(versionId) ? after : versionsForNewRuns.before();
        return needed.version() != null;
    }

    /**
     * What guardian-server names for new runs: the published version, also before it is in effect, and the previous one
     * until then. Only those that have a stage in this service, whether this instance can use them or not.
     */
    public List<UUID> versionIdsForNewRuns(Instant now) {
        return versionsForNewRuns.at(now).ids();
    }
}
