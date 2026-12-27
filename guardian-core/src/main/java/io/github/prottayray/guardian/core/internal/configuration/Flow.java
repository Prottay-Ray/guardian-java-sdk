package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * A flow with its current setting and every version that a run can have.
 *
 * @param projectId changes when somebody moves the flow to another project
 * @param enforcementMode what counts here, also when only this application monitors the flow
 * @param monitoredByService whether the properties of this application say that it never enforces the flow
 * @param deliveredVersionIds every version that a run can have, whether this instance can use it or not. The newest is
 *     the first
 * @param versions all versions that can be used, by their ID
 * @param unusableVersions the numbers of the versions that this instance has but cannot use, by their ID
 * @param matchers the request matchers of this service in all versions that a run can have, each of them once
 * @param waitingMatchers the same for the version that waits. Only a run that started with it elsewhere needs them
 */
public record Flow(
        long id,
        long projectId,
        String name,
        boolean enabled,
        EnforcementMode enforcementMode,
        boolean monitoredByService,
        List<UUID> deliveredVersionIds,
        Map<UUID, FlowVersion> versions,
        Map<UUID, Long> unusableVersions,
        VersionsForNewRuns versionsForNewRuns,
        List<Expression> matchers,
        List<Expression> waitingMatchers) {

    /** The matchers of all versions, also of the one that waits. */
    public Stream<Expression> allMatchers() {
        return Stream.concat(matchers.stream(), waitingMatchers.stream()).distinct();
    }

    /** The version of a run that is in progress. Empty when it is not loaded yet or cannot be used. */
    public Optional<FlowVersion> version(UUID versionId) {
        return Optional.ofNullable(versions.get(versionId));
    }

    /** Whether guardian-server named this version. Then it is only not loaded yet, or cannot be used. */
    public boolean isDelivered(UUID versionId) {
        return deliveredVersionIds.contains(versionId);
    }

    /**
     * Whether guardian-server named this version for new runs, but without a stage in this service. So nothing is
     * missing here.
     */
    public boolean isWithoutStageHere(UUID versionId) {
        return versionsForNewRuns.ids().anyMatch(versionId::equals) && !isDelivered(versionId);
    }

    /** Whether the version waits until all connected instances have it. Then no run starts with it here. */
    public boolean isWaiting(UUID versionId) {
        return versionId.equals(versionsForNewRuns.waitingId());
    }

    /** Whether the flow runs. If not, its first version still waits, and nothing is checked in any mode. */
    public boolean hasStarted() {
        return versionsForNewRuns.publishedId() != null;
    }

    /** Names of the stages of this service that need server-side storage now, in any version that a run can have. */
    public List<String> stagesWithServerSideStorage() {
        return stagesWithServerSideStorage(version -> !isWaiting(version.id()));
    }

    /** The same for the version that waits. */
    public List<String> waitingStagesWithServerSideStorage() {
        return stagesWithServerSideStorage(version -> isWaiting(version.id()));
    }

    private List<String> stagesWithServerSideStorage(Predicate<FlowVersion> which) {
        return versions.values().stream()
                .filter(which)
                .flatMap(version -> version.stagesWithServerSideStorage().stream())
                .map(Stage::name)
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * The version for a run that starts now. Empty when the first version of the flow still waits, when its version no
     * longer involves this service, or when no version of it can be used.
     */
    public Optional<FlowVersion> versionForNewRuns() {
        return Optional.ofNullable(versionsForNewRuns.current().version());
    }

    /**
     * The stages of the version that a run should have when it starts now, but that this instance cannot check, not even
     * with an older version. {@code ENFORCE} must not let their requests pass.
     */
    public List<UncheckableStage> uncheckableStages() {
        return versionsForNewRuns.current().uncheckable();
    }

    /** The version that waits and the one that new runs should have, when they have a stage in this service. */
    public List<UUID> versionIdsForNewRuns() {
        return Stream.concat(
                        Stream.ofNullable(versionsForNewRuns.waitingId()),
                        Stream.ofNullable(versionsForNewRuns.publishedId()))
                .filter(this::isDelivered)
                .distinct()
                .toList();
    }

    /** All delivered versions: first those that guardian-server names for new runs, then the others, the newest first. */
    public List<UUID> versionIdsByImportance() {
        return Stream.concat(versionsForNewRuns.ids().filter(this::isDelivered), deliveredVersionIds.stream())
                .distinct()
                .toList();
    }
}
