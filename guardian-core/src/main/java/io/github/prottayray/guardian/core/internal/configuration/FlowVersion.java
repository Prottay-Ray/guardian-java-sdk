package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * One version of a flow, with all of its stages, also those of other services. It never changes.
 *
 * @param number for people. Only the ID says which version it is
 * @param sharesRequests whether another flow of the project can allow a request that has no run of this one
 */
public record FlowVersion(
        UUID id,
        long number,
        boolean contextPropagationEnabled,
        boolean sharesRequests,
        List<Stage> stages,
        List<Connector> connectors) {

    public Optional<Stage> stage(String stageKey) {
        return stages.stream().filter(stage -> stage.key().equals(stageKey)).findFirst();
    }

    public boolean connects(Stage from, Stage to) {
        return connectors.contains(new Connector(from.key(), to.key()));
    }

    /** Whether runs use both storages, so that a client could bring an older state back to the store. */
    public boolean usesBothStorages() {
        return stages.stream().anyMatch(stage -> stage.isStoredIn(StoragePolicy.CLIENT))
                && stages.stream().anyMatch(stage -> stage.isStoredIn(StoragePolicy.SERVER) || stage.storesEnd());
    }

    /** The stages of this service whose run or its end is in the store before or after them, or that look for it there. */
    List<Stage> stagesWithServerSideStorage() {
        return stages.stream()
                .filter(Stage::ownedByThisService)
                .filter(stage -> stage.isStoredIn(StoragePolicy.SERVER)
                        || stage.storesEnd()
                        || stage.findsRunByLookup(true)
                        || stages.stream()
                                .anyMatch(before -> before.isStoredIn(StoragePolicy.SERVER) && connects(before, stage)))
                .toList();
    }

    public boolean hasPredecessor(Stage stage) {
        return connectors.stream().anyMatch(connector -> connector.toStageKey().equals(stage.key()));
    }

    public List<Stage> successors(Stage stage) {
        return stages.stream().filter(next -> connects(stage, next)).toList();
    }
}
