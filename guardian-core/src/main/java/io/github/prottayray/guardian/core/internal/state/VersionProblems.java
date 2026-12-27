package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.UnreadableSetting;
import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion;
import io.github.prottayray.guardian.core.internal.configuration.VersionProblem.Kind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Why this instance does not do what the console shows for a version.
 *
 * @param unusable the versions that cannot be used, by their ID
 * @param unreadable the flows whose setting cannot be read, by the versions that it names for new runs
 */
record VersionProblems(Map<UUID, Kind> unusable, Map<UUID, UnreadableSetting> unreadable) {

    /** guardian-server shows a code that it does not know with the advice to update the SDK, which is right here. */
    static final String SETTING_UNREADABLE = "SETTING_UNREADABLE";

    static VersionProblems of(Configuration configuration) {
        Map<UUID, Kind> unusable = new HashMap<>();
        for (UnusableVersion version : configuration.unusableVersions()) {
            unusable.put(version.versionId(), version.problem().kind());
        }
        Map<UUID, UnreadableSetting> unreadable = new HashMap<>();
        for (UnreadableSetting setting : configuration.unreadableSettings()) {
            setting.versionIds().forEach(id -> unreadable.put(id, setting));
        }
        return new VersionProblems(unusable, unreadable);
    }

    boolean isUnreadable(UUID versionId) {
        return unreadable.containsKey(versionId);
    }

    /** The name of the problem, or null when there is none. */
    @Nullable String of(Flow flow, UUID versionId) {
        if (flow.version(versionId).isEmpty()) {
            return unusable.getOrDefault(versionId, Kind.NOT_LOADED).name();
        }
        return isUnreadable(versionId) ? SETTING_UNREADABLE : null;
    }

    /** Versions that new runs do not use here, because the setting that names them cannot be read. */
    List<InstanceState.Version> withoutFlow(Configuration configuration, List<InstanceState.Version> reported) {
        Set<UUID> known = reported.stream().map(InstanceState.Version::id).collect(Collectors.toSet());
        return unreadable.entrySet().stream()
                .filter(entry -> !known.contains(entry.getKey()))
                .map(entry -> new InstanceState.Version(
                        entry.getKey(),
                        SETTING_UNREADABLE,
                        // Without a last setting, the requests pass. False would say that they are refused.
                        entry.getValue().usesLastSetting() ? true : null,
                        configuration
                                .flow(entry.getValue().flowId())
                                .filter(Flow::monitoredByService)
                                .isPresent(),
                        List.of(),
                        List.of()))
                .toList();
    }
}
