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
import java.util.stream.Stream;

/** The stages with requests that guardian-server has not heard of yet. Only one thread may use it. */
final class StageMatches {

    private final Map<UUID, Set<String>> unsent = new HashMap<>();
    private final Map<UUID, KnownVersion> versions = new HashMap<>();
    // By flow and matcher and not by version, as guardian-server keeps them. Otherwise every instance would report the
    // same stages again after each new version.
    private final Set<WatchedStage> everSent = new HashSet<>();

    /** Adds what matched since the last call. */
    void collect(Configuration configuration) {
        // First all matchers, because stages can share one.
        Set<Expression> matched = configuration.flows().stream()
                .flatMap(Flow::allMatchers)
                .filter(matcher -> matcher.matchMemory().take())
                .collect(Collectors.toSet());
        versions.clear();
        configuration
                .flows()
                .forEach(flow -> flow.versions()
                        .forEach((id, version) -> versions.put(id, new KnownVersion(flow.id(), version))));
        versions.forEach((id, version) -> version.ownStages()
                .filter(stage -> matched.contains(stage.requestMatcher()))
                .forEach(stage ->
                        unsent.computeIfAbsent(id, unknown -> new TreeSet<>()).add(stage.key())));
        unsent.keySet().retainAll(versions.keySet());
        everSent.retainAll(versions.values().stream()
                .flatMap(version -> version.ownStages().map(version::watched))
                .collect(Collectors.toSet()));
    }

    /** Whether the state has a request of a stage that this instance has never reported with its matcher. */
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

    private Set<WatchedStage> stagesWithRequests(InstanceState state) {
        Set<WatchedStage> stages = new HashSet<>();
        for (InstanceState.Version reported : state.versions()) {
            KnownVersion version = versions.get(reported.id());
            if (version != null) {
                Set<String> keys = Set.copyOf(reported.matchedStageKeys());
                version.ownStages()
                        .filter(stage -> keys.contains(stage.key()))
                        .map(version::watched)
                        .forEach(stages::add);
            }
        }
        return stages;
    }

    private record KnownVersion(long flowId, FlowVersion version) {

        private Stream<Stage> ownStages() {
            return version.stages().stream().filter(Stage::ownedByThisService);
        }

        private WatchedStage watched(Stage stage) {
            return new WatchedStage(flowId, stage.key(), stage.requestMatcher().toString());
        }
    }

    /** A stage with the text of its matcher, because requests that fit another one say nothing about it. */
    private record WatchedStage(long flowId, String stageKey, String matcher) {}
}
