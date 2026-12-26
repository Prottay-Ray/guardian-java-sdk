package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds stages of this service that no handler of the application can answer, mostly because of a wrong path. A false
 * alarm would be worse than none, so there are three conditions: no known handler fits, this was also so at the last
 * search, because an application can register handlers later, and no request has done such a stage yet.
 */
final class UnhandledStages {

    private static final Logger LOG = LoggerFactory.getLogger(UnhandledStages.class);
    // An application without all of its handlers, such as one for background jobs, must not fill the log.
    private static final int MOST_LOGGED = 5;

    private final Handlers handlers;
    // By the text of their matchers, because another version can have the same stage with another path.
    private final Set<String> done = ConcurrentHashMap.newKeySet();
    private Set<Place> suspected = Set.of();
    private Set<Place> certain = Set.of();
    private final Set<Place> logged = new HashSet<>();

    UnhandledStages(Handlers handlers) {
        this.handlers = handlers;
    }

    /** A request has done the stage, so something answers it. */
    void stageDone(Stage stage) {
        String matcher = stage.requestMatcher().toString();
        // Every request comes here, and mostly it is known already.
        if (!done.contains(matcher)) {
            done.add(matcher);
        }
    }

    /** Searches in the versions that new runs use, and writes to the log what is new. */
    void search(Configuration configuration, Instant now) {
        Map<Place, Case> found = new LinkedHashMap<>();
        handlers.find()
                .ifPresent(known -> configuration.flows().stream()
                        .flatMap(flow -> stagesForNewRuns(flow, now))
                        .filter(one -> isUnhandled(one.stage(), known))
                        .forEach(one -> found.put(one.place(), one)));
        Set<Place> foundTwice = new HashSet<>(found.keySet());
        foundTwice.retainAll(suspected);
        logged.retainAll(foundTwice);
        warn(found.entrySet().stream()
                .filter(one -> foundTwice.contains(one.getKey())
                        && one.getValue().flow().enabled())
                .filter(one -> logged.add(one.getKey()))
                .map(Map.Entry::getValue)
                .toList());
        certain = foundTwice;
        suspected = Set.copyOf(found.keySet());
        forgetOld(configuration);
    }

    List<String> of(UUID versionId) {
        return certain.stream()
                .filter(place -> place.versionId().equals(versionId))
                .map(Place::stageKey)
                .sorted()
                .toList();
    }

    private static Stream<Case> stagesForNewRuns(Flow flow, Instant now) {
        return flow.versionIdsForNewRuns(now).stream()
                .flatMap(id -> flow.version(id).stream())
                .flatMap(version -> version.stages().stream()
                        .map(stage -> new Case(new Place(version.id(), stage.key()), flow, stage)));
    }

    private boolean isUnhandled(Stage stage, List<HandledRequests> known) {
        return stage.ownedByThisService()
                && !done.contains(stage.requestMatcher().toString())
                && known.stream().noneMatch(stage.requestMatcher()::canBeHandledBy);
    }

    private static void warn(List<Case> stages) {
        for (Case one : stages.subList(0, Math.min(stages.size(), MOST_LOGGED))) {
            LOG.warn(
                    "No handler of this application fits stage \"{}\" of flow \"{}\" ({}), so no request can do it."
                            + " Compare its matcher with the method and the path of the handler, which begins after the"
                            + " context path: {}",
                    one.stage().name(),
                    one.flow().name(),
                    one.flow().id(),
                    one.stage().requestMatcher().shortText());
        }
        if (stages.size() > MOST_LOGGED) {
            LOG.warn(
                    "No handler of this application fits {} more stages. The console shows all of them",
                    stages.size() - MOST_LOGGED);
        }
    }

    private void forgetOld(Configuration configuration) {
        Set<String> matchers = new HashSet<>();
        for (Flow flow : configuration.flows()) {
            flow.matchers().forEach(matcher -> matchers.add(matcher.toString()));
        }
        done.removeIf(Predicate.not(matchers::contains));
    }

    private record Place(UUID versionId, String stageKey) {}

    private record Case(Place place, Flow flow, Stage stage) {}
}
