package io.github.prottayray.guardian.core.internal.configuration;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Puts settings and versions together. A version that cannot be used affects only its own flow. */
final class ConfigurationCompiler {

    private final Set<Long> monitoredFlows;

    /**
     * Creates a compiler.
     *
     * @param monitoredFlows IDs of flows that this application never enforces
     */
    ConfigurationCompiler(Set<Long> monitoredFlows) {
        this.monitoredFlows = monitoredFlows;
    }

    /**
     * Creates the configuration. Older versions can still be missing.
     *
     * @param current the configuration that is in use, or null
     */
    Configuration compile(FlowSettings settings, LoadedVersions versions, @Nullable Configuration current) {
        List<DeliveredFlow> flows = settings.flows().stream()
                .map(setting -> new DeliveredFlow(
                        setting,
                        monitoredFlows.contains(setting.flowId()),
                        versions,
                        lastUsed(current, setting.flowId())))
                .toList();
        return new Configuration(
                settings.delivered().snapshotId(),
                settings.environment(),
                settings.delivered().audienceId(),
                flows.stream()
                        .map(DeliveredFlow::toFlow)
                        .sorted(Comparator.comparingLong(Flow::id))
                        .toList(),
                flows.stream().flatMap(flow -> flow.unusableVersions().stream()).toList(),
                settings.unreadable());
    }

    private static @Nullable FlowVersion lastUsed(@Nullable Configuration current, long flowId) {
        return Optional.ofNullable(current)
                .flatMap(configuration -> configuration.flow(flowId))
                .flatMap(Flow::versionForNewRuns)
                .orElse(null);
    }
}
