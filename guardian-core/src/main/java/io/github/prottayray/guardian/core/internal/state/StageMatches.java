package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/** The stages with requests that guardian-server has not heard of yet. Only one thread may use it. */
final class StageMatches {

    private final Map<UUID, Set<String>> unsent = new HashMap<>();
    private final Map<UUID, Long> flowsOfVersions = new HashMap<>();
    // By flow and not by version, as guardian-server keeps them. Otherwise every instance would report the same stages
    // again after each new version.
    private final Set<FlowStage> everSent = new HashSet<>();

    /** Adds what matched since the last call. */
    void collect(Configuration configuration) {
        // First all matchers, because stages can share one.
        Set<Expression> matched = configuration.flows().stream()
                .flatMap(flow -> flow.matchers().stream())
                .filter(matcher -> matcher.matchMemory().take())
                .collect(Collectors.toSet());
        Map<UUID, FlowVersion> versions = new HashMap<>();
        flowsOfVersions.clear();
        for (Flow flow : configuration.flows()) {
            versions.putAll(flow.versions());
            flow.versions().keySet().forEach(id -> flowsOfVersions.put(id, flow.id()));
        }
        versions.forEach((id, version) -> version.stages().stream()
                .filter(Stage::ownedByThisService)
                .filter(stage -> matched.contains(stage.requestMatcher()))
                .forEach(stage ->
                        unsent.computeIfAbsent(id, unknown -> new TreeSet<>()).add(stage.key())));
        unsent.keySet().retainAll(versions.keySet());
        everSent.removeIf(stage -> !flowsOfVersions.containsValue(stage.flowId()));
    }

    /** Whether the state has a request of a stage that this instance has never reported. */
    boolean hasFirstRequest(InstanceState state) {
        return !everSent.containsAll(stagesWithRequests(state));
    }

    List<String> of(UUID versionId) {
        return List.copyOf(unsent.getOrDefault(versionId, Set.of()));
    }

    /** Forgets what guardian-server knows now. */
    void sent(InstanceState state) {
        everSent.addAll(stagesWithRequests(state));
        state.versions()
                .forEach(version ->
                        unsent.getOrDefault(version.id(), new HashSet<>()).removeAll(version.matchedStageKeys()));
    }

    private Set<FlowStage> stagesWithRequests(InstanceState state) {
        return state.versions().stream()
                .filter(version -> flowsOfVersions.containsKey(version.id()))
                .flatMap(version -> version.matchedStageKeys().stream()
                        .map(key -> new FlowStage(flowsOfVersions.get(version.id()), key)))
                .collect(Collectors.toSet());
    }

    private record FlowStage(long flowId, String stageKey) {}
}
