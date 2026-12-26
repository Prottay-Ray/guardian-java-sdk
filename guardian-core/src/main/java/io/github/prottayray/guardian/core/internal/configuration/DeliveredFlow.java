package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Has the versions of one flow and decides which of them new runs use. */
final class DeliveredFlow {

    private final FlowSetting setting;
    private final Map<UUID, CompiledVersion> versions = new LinkedHashMap<>();

    DeliveredFlow(FlowSetting setting, LoadedVersions loaded) {
        this.setting = setting;
        for (UUID id : setting.versionIds()) {
            CompiledVersion version = loaded.get(id);
            if (version != null) {
                versions.put(id, version);
            }
        }
    }

    long id() {
        return setting.flowId();
    }

    /**
     * Creates the flow.
     *
     * @param lastUsed the version that new runs of this instance used so far, or null
     */
    Flow toFlow(@Nullable FlowVersion lastUsed) {
        Map<UUID, FlowVersion> usable = new LinkedHashMap<>();
        versions.values().stream()
                .filter(version -> version.version() != null)
                .forEach(version -> usable.put(version.id(), version.version()));
        FlowVersion previous = setting.previousVersionId() == null ? null : usable.get(setting.previousVersionId());
        return new Flow(
                setting.flowId(),
                setting.projectId(),
                setting.flowName(),
                setting.enabled(),
                setting.enforcementMode(),
                Set.copyOf(setting.versionIds()),
                Map.copyOf(usable),
                new VersionsForNewRuns(
                        previous,
                        setting.effectiveAt(),
                        published(usable, previous, lastUsed),
                        delivered(setting.publishedVersionId(), setting.previousVersionId()),
                        delivered(setting.publishedVersionId())),
                matchers(usable.values()));
    }

    private List<UUID> delivered(@Nullable UUID... ids) {
        return Stream.of(ids)
                .filter(Objects::nonNull)
                .filter(setting.versionIds()::contains)
                .distinct()
                .toList();
    }

    // Expressions with the same text are the same object.
    private static List<Expression> matchers(Collection<FlowVersion> versions) {
        return versions.stream()
                .flatMap(version -> version.stages().stream())
                .filter(Stage::ownedByThisService)
                .map(Stage::requestMatcher)
                .distinct()
                .toList();
    }

    private @Nullable FlowVersion published(
            Map<UUID, FlowVersion> usable, @Nullable FlowVersion previous, @Nullable FlowVersion lastUsed) {
        // The server leaves out a published version that no longer has a stage in this service.
        if (!setting.versionIds().contains(setting.publishedVersionId())) {
            return null;
        }
        return Optional.ofNullable(usable.get(setting.publishedVersionId()))
                .or(() -> Optional.ofNullable(previous))
                .or(() -> Optional.ofNullable(lastUsed).filter(version -> usable.containsKey(version.id())))
                .orElse(null);
    }

    List<UnusableVersion> unusableVersions() {
        return versions.values().stream()
                .filter(version -> version.problem() != null)
                .map(version -> new UnusableVersion(
                        setting.flowId(),
                        setting.flowName(),
                        version.id(),
                        version.number(),
                        Objects.requireNonNull(version.problem())))
                .toList();
    }
}
