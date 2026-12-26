package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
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

    /** Adds what matched since the last call. */
    void collect(Configuration configuration) {
        // First all matchers, because stages can share one.
        Set<Expression> matched = configuration.flows().stream()
                .flatMap(flow -> flow.matchers().stream())
                .filter(matcher -> matcher.matchMemory().take())
                .collect(Collectors.toSet());
        Map<UUID, FlowVersion> versions = new HashMap<>();
        configuration.flows().forEach(flow -> versions.putAll(flow.versions()));
        versions.forEach((id, version) -> version.stages().stream()
                .filter(Stage::ownedByThisService)
                .filter(stage -> matched.contains(stage.requestMatcher()))
                .forEach(stage ->
                        unsent.computeIfAbsent(id, unknown -> new TreeSet<>()).add(stage.key())));
        unsent.keySet().retainAll(versions.keySet());
    }

    List<String> of(UUID versionId) {
        return List.copyOf(unsent.getOrDefault(versionId, Set.of()));
    }

    /** Forgets what guardian-server knows now. */
    void sent(InstanceState state) {
        state.versions()
                .forEach(version ->
                        unsent.getOrDefault(version.id(), new HashSet<>()).removeAll(version.matchedStageKeys()));
    }
}
