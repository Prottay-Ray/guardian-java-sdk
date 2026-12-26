package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Puts settings and versions together. A version that cannot be used affects only its own flow. */
final class ConfigurationCompiler {

    private final Clock clock;

    ConfigurationCompiler(Clock clock) {
        this.clock = clock;
    }

    /**
     * Creates the configuration. Older versions can still be missing.
     *
     * @param current the configuration that is in use, or null
     */
    Configuration compile(FlowSettings settings, LoadedVersions versions, @Nullable Configuration current) {
        Instant now = clock.instant();
        List<DeliveredFlow> flows = settings.flows().stream()
                .map(setting -> new DeliveredFlow(setting, versions, lastUsed(current, setting.flowId(), now)))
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

    private static @Nullable FlowVersion lastUsed(@Nullable Configuration current, long flowId, Instant now) {
        return Optional.ofNullable(current)
                .flatMap(configuration -> configuration.flow(flowId))
                .flatMap(flow -> flow.versionForNewRuns(now))
                .orElse(null);
    }
}
