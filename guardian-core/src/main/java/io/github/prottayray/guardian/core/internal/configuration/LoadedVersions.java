package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The versions that this instance has. A version never changes, so it is loaded and compiled only once. Only one
 * thread may use it.
 */
final class LoadedVersions {

    private final SharedExpressions expressions = new SharedExpressions();
    private final FlowVersionReader reader;
    private final Map<UUID, CompiledVersion> versions = new HashMap<>();

    LoadedVersions(String serviceName) {
        this.reader = new FlowVersionReader(serviceName, expressions);
    }

    /** Loads those that are missing. The server leaves out a version that is no longer in the settings. */
    void load(ConfigurationDelivery delivery, List<UUID> ids) throws ConfigurationLoadException, JsonException {
        List<UUID> missing =
                ids.stream().filter(id -> !versions.containsKey(id)).distinct().toList();
        // One part after the other, so that not all of them are in memory as JSON at the same time.
        for (int start = 0; start < missing.size(); start += ConfigurationClient.MAX_VERSIONS) {
            int end = Math.min(start + ConfigurationClient.MAX_VERSIONS, missing.size());
            for (JsonObject version : delivery.loadVersions(missing.subList(start, end))) {
                add(version);
            }
        }
    }

    void add(JsonObject json) throws JsonException {
        CompiledVersion version = CompiledVersion.compile(json, reader);
        versions.put(version.id(), version);
    }

    boolean has(UUID id) {
        return versions.containsKey(id);
    }

    boolean hasAll(Collection<UUID> ids) {
        return versions.keySet().containsAll(ids);
    }

    /** The older versions of all flows that otherwise have no version for new runs. */
    List<UUID> insteadOfUnusable(List<FlowSetting> flows) {
        return flows.stream()
                .filter(flow -> !flow.versionsForNewRuns().isEmpty()
                        && flow.versionsForNewRuns().stream().noneMatch(this::isUsable))
                .flatMap(flow -> flow.versionIds().stream())
                .toList();
    }

    private boolean isUsable(UUID id) {
        CompiledVersion version = versions.get(id);
        return version != null && version.version() != null;
    }

    @Nullable CompiledVersion get(UUID id) {
        return versions.get(id);
    }

    /** Forgets all others, which no run can have any more. */
    void keepOnly(Collection<UUID> ids) {
        versions.keySet().retainAll(Set.copyOf(ids));
        expressions.removeUnused();
    }

    /** These versions as they are saved. Each of them has to be there. */
    List<String> packed(Collection<UUID> ids) {
        return ids.stream()
                .map(id -> Objects.requireNonNull(versions.get(id)).packed())
                .toList();
    }
}
