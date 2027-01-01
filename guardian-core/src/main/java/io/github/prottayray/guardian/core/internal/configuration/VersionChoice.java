package io.github.prottayray.guardian.core.internal.configuration;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

// Decision 4 has the reasons. lastUsed is the version that new runs of this instance used so far, or null.
final class VersionChoice {

    private final FlowSetting setting;
    private final Map<UUID, CompiledVersion> versions;
    private final @Nullable FlowVersion lastUsed;

    VersionChoice(FlowSetting setting, Map<UUID, CompiledVersion> versions, @Nullable FlowVersion lastUsed) {
        this.setting = setting;
        this.versions = versions;
        this.lastUsed = lastUsed;
    }

    VersionForNewRuns choose() {
        if (setting.versionsForNewRuns().isEmpty()) {
            return VersionForNewRuns.NONE;
        }
        UUID published = setting.publishedVersionId();
        CompiledVersion version = versions.get(published);
        FlowVersion usable = Optional.ofNullable(usable(published))
                .or(() -> Optional.ofNullable(usable(setting.previousVersionId())))
                .or(() -> Optional.ofNullable(lastUsed).filter(last -> usable(last.id()) != null && !isWaiting(last)))
                .or(() -> newestBefore(version))
                .orElse(null);
        return new VersionForNewRuns(
                usable,
                usable == null && version != null && version.recognized() != null
                        ? version.recognized().stages()
                        : List.of());
    }

    private @Nullable FlowVersion usable(@Nullable UUID id) {
        CompiledVersion version = versions.get(id);
        return version == null ? null : version.version();
    }

    // Runs must not start with it, whatever is wrong with the published one.
    private boolean isWaiting(FlowVersion version) {
        return version.id().equals(setting.nextVersionId());
    }

    private Optional<FlowVersion> newestBefore(@Nullable CompiledVersion wanted) {
        return wanted == null
                ? Optional.empty()
                : versions.values().stream()
                        .map(CompiledVersion::version)
                        .filter(Objects::nonNull)
                        .filter(version -> version.number() < wanted.number())
                        .filter(version -> !isWaiting(version))
                        .max(Comparator.comparingLong(FlowVersion::number));
    }
}
