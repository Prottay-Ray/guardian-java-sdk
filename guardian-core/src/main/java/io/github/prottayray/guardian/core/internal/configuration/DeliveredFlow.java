package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion.Effect;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Has the versions of one flow. */
final class DeliveredFlow {

    private final FlowSetting setting;
    private final boolean isMonitoredHere;
    private final Map<UUID, CompiledVersion> versions = new LinkedHashMap<>();
    private final VersionsForNewRuns forNewRuns;

    /**
     * Creates it.
     *
     * @param isMonitoredHere whether this application never enforces the flow
     * @param lastUsed the version that new runs of this instance used so far, or null
     */
    DeliveredFlow(FlowSetting setting, boolean isMonitoredHere, LoadedVersions loaded, @Nullable FlowVersion lastUsed) {
        this.setting = isMonitoredHere ? setting.monitored() : setting;
        this.isMonitoredHere = isMonitoredHere;
        for (UUID id : setting.versionIds()) {
            CompiledVersion version = loaded.get(id);
            if (version != null) {
                versions.put(id, version);
            }
        }
        this.forNewRuns = new VersionChoice(setting, versions, lastUsed).choose();
    }

    Flow toFlow() {
        Map<UUID, FlowVersion> usable = new LinkedHashMap<>();
        versions.values().stream()
                .filter(version -> version.version() != null)
                .forEach(version -> usable.put(version.id(), version.version()));
        return new Flow(
                setting.flowId(),
                setting.projectId(),
                setting.flowName(),
                setting.enabled(),
                setting.enforcementMode(),
                isMonitoredHere,
                Set.copyOf(setting.versionIds()),
                Map.copyOf(usable),
                versions.values().stream()
                        .filter(version -> version.version() == null)
                        .collect(Collectors.toUnmodifiableMap(CompiledVersion::id, CompiledVersion::number)),
                forNewRuns,
                matchers());
    }

    // Expressions with the same text are the same object.
    private List<Expression> matchers() {
        return versions.values().stream()
                .flatMap(DeliveredFlow::matchers)
                .distinct()
                .toList();
    }

    private static Stream<Expression> matchers(CompiledVersion version) {
        return version.version() == null
                ? Objects.requireNonNull(version.recognized()).stages().stream().map(UncheckableStage::requestMatcher)
                : version.version().stages().stream()
                        .filter(Stage::ownedByThisService)
                        .map(Stage::requestMatcher);
    }

    List<UnusableVersion> unusableVersions() {
        return versions.values().stream()
                .filter(version -> version.problem() != null)
                .map(version -> new UnusableVersion(
                        setting.flowId(),
                        setting.flowName(),
                        setting.enabled(),
                        setting.enforcementMode(),
                        version.id(),
                        version.number(),
                        Objects.requireNonNull(version.problem()),
                        effectOf(version)))
                .toList();
    }

    // The time until a published version is in effect is short, and nobody computes this again when it is over. So only
    // what holds from then on counts.
    private Effect effectOf(CompiledVersion version) {
        VersionForNewRuns needed = forNewRuns.after();
        if (!needed.ids().contains(version.id())) {
            return Effect.RUNS_IN_PROGRESS;
        }
        if (needed.version() != null) {
            return Effect.OLDER_VERSION;
        }
        return Objects.requireNonNull(version.recognized()).isComplete() ? Effect.UNAVAILABLE : Effect.UNPROTECTED;
    }
}
