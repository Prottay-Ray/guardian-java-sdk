package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What guardian-server hears about this instance. It contains nothing of a request.
 *
 * @param serverSideStorage the type of the configured store for runs, or null
 */
record InstanceState(@Nullable String serverSideStorage, List<Version> versions) {

    static final int MOST_VERSIONS = 200;
    // guardian-server accepts 64 KB. The versions without their stages need up to 35 KB of it.
    private static final int MOST_STAGE_KEYS = 600;

    /** Shortens a report to what guardian-server accepts, and keeps the versions with a problem. */
    static InstanceState of(@Nullable String serverSideStorage, List<Version> versions) {
        List<Version> kept = new ArrayList<>();
        int room = MOST_STAGE_KEYS;
        for (Version version : versions.stream()
                .sorted(Comparator.comparing(version -> version.problem() == null))
                .limit(MOST_VERSIONS)
                .toList()) {
            List<String> unhandled = first(room, version.unhandledStageKeys());
            room -= unhandled.size();
            List<String> matched = first(room, version.matchedStageKeys());
            room -= matched.size();
            kept.add(new Version(version.id(), version.problem(), unhandled, matched));
        }
        return new InstanceState(serverSideStorage, kept);
    }

    private static List<String> first(int count, List<String> keys) {
        return keys.subList(0, Math.min(count, keys.size()));
    }

    /** The same without what changes with every request. */
    InstanceState withoutMatches() {
        return new InstanceState(
                serverSideStorage,
                versions.stream()
                        .map(version ->
                                new Version(version.id(), version.problem(), version.unhandledStageKeys(), List.of()))
                        .toList());
    }

    String toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("serverSideStorage", serverSideStorage);
        json.put("versions", versions.stream().map(Version::toJson).toList());
        return new String(JsonWriter.write(json), StandardCharsets.UTF_8);
    }

    /**
     * A version that new runs use, now or soon.
     *
     * @param problem why this instance cannot use it, or null
     */
    record Version(UUID id, @Nullable String problem, List<String> unhandledStageKeys, List<String> matchedStageKeys) {

        private Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("flowVersionId", id.toString());
            json.put("problem", problem);
            json.put("unhandledStageKeys", unhandledStageKeys);
            json.put("matchedStageKeys", matchedStageKeys);
            return json;
        }
    }
}
