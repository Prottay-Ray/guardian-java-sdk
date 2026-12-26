package io.github.prottayray.guardian.core.internal.configuration;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Decides which version new runs of a flow start with. Decision 4 has the reasons.
 *
 * @param versions those that are there, by their ID
 * @param lastUsed the version that new runs of this instance used so far, or null
 */
record VersionChoice(
        FlowSetting setting,
        Map<UUID, CompiledVersion> versions,
        @Nullable FlowVersion lastUsed) {

    VersionsForNewRuns choose() {
        UUID published = setting.publishedVersionId();
        UUID previous = setting.previousVersionId();
        List<UUID> idsBefore = Stream.concat(delivered(published), delivered(previous))
                .distinct()
                .toList();
        return new VersionsForNewRuns(
                insteadOf(previous, idsBefore),
                setting.effectiveAt(),
                insteadOf(published, delivered(published).toList()));
    }

    // The server leaves out a version that has no stage in this service.
    private Stream<UUID> delivered(@Nullable UUID id) {
        return Stream.ofNullable(id).filter(setting.versionIds()::contains);
    }

    /** Takes the wanted version, or an older one when it cannot be used. */
    private VersionForNewRuns insteadOf(@Nullable UUID wanted, List<UUID> ids) {
        if (delivered(wanted).findAny().isEmpty()) {
            return new VersionForNewRuns(null, List.of(), ids);
        }
        CompiledVersion version = versions.get(wanted);
        FlowVersion usable = Optional.ofNullable(usable(wanted))
                .or(() -> Optional.ofNullable(usable(setting.previousVersionId())))
                .or(() -> Optional.ofNullable(lastUsed).filter(last -> usable(last.id()) != null && isInEffect(last)))
                .or(() -> newestBefore(version))
                .orElse(null);
        return new VersionForNewRuns(
                usable,
                usable == null && version != null && version.recognized() != null
                        ? version.recognized().stages()
                        : List.of(),
                ids);
    }

    private @Nullable FlowVersion usable(@Nullable UUID id) {
        CompiledVersion version = versions.get(id);
        return version == null ? null : version.version();
    }

    // The published version only comes here instead of the previous one, before it is in effect.
    private boolean isInEffect(FlowVersion version) {
        return !version.id().equals(setting.publishedVersionId());
    }

    private Optional<FlowVersion> newestBefore(@Nullable CompiledVersion wanted) {
        return wanted == null
                ? Optional.empty()
                : versions.values().stream()
                        .map(CompiledVersion::version)
                        .filter(Objects::nonNull)
                        .filter(version -> version.number() < wanted.number())
                        .filter(this::isInEffect)
                        .max(Comparator.comparingLong(FlowVersion::number));
    }
}
