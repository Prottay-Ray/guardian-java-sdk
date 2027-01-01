package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/*
 * A new version waits until every instance has reported it, so those that wait come first, and then the published ones.
 * With the others, going back to an older version starts at once.
 */
final class ReportedVersions {

    private static final int WAITING = 0;
    private static final int PUBLISHED = 1;
    private static final int OTHERS = 2;

    private final UnhandledStages unhandledStages;
    private final StageMatches matches;

    ReportedVersions(UnhandledStages unhandledStages, StageMatches matches) {
        this.unhandledStages = unhandledStages;
        this.matches = matches;
    }

    // Begins with those that matter most, because a report has room for only so many.
    List<InstanceState.Version> of(Configuration configuration) {
        VersionProblems problems = VersionProblems.of(configuration);
        List<Ranked> versions = new ArrayList<>();
        for (Flow flow : configuration.flows()) {
            List<UUID> forNewRuns = flow.versionIdsForNewRuns();
            List<UUID> all = flow.versionIdsByImportance();
            List<UUID> others =
                    all.stream().filter(id -> !forNewRuns.contains(id)).toList();
            for (UUID id : all) {
                boolean isForNewRuns = forNewRuns.contains(id);
                int rank = isForNewRuns ? PUBLISHED : OTHERS + others.indexOf(id);
                versions.add(new Ranked(
                        flow.isWaiting(id) || problems.isUnreadable(id) ? WAITING : rank,
                        describe(flow, id, problems.of(flow, id), isForNewRuns)));
            }
        }
        problems.withoutFlow(
                        configuration, versions.stream().map(Ranked::version).toList())
                .forEach(version -> versions.add(new Ranked(WAITING, version)));
        return versions.stream()
                .sorted(Comparator.comparingInt(Ranked::rank)
                        .thenComparing(ranked -> ranked.version().problem() == null))
                .map(Ranked::version)
                .toList();
    }

    // No run starts with an older version, so nobody has to know about its stages.
    private InstanceState.Version describe(Flow flow, UUID id, @Nullable String problem, boolean isForNewRuns) {
        return new InstanceState.Version(
                id,
                problem,
                problem == null ? null : flow.versionForNewRuns().isPresent(),
                flow.monitoredByService(),
                isForNewRuns ? unhandledStages.of(id) : List.of(),
                isForNewRuns ? matches.of(id) : List.of());
    }

    private record Ranked(int rank, InstanceState.Version version) {}
}
