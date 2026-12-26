package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.Optional;

/** One version of a flow, with all of its stages, also those of other services. It never changes. */
public record FlowVersion(
        long id, long number, boolean contextPropagationEnabled, List<Stage> stages, List<Connector> connectors) {

    public Optional<Stage> stage(long stageId) {
        return stages.stream().filter(stage -> stage.id() == stageId).findFirst();
    }

    public boolean connects(Stage from, Stage to) {
        return connectors.contains(new Connector(from.id(), to.id()));
    }

    /** Whether runs use both storages, so that a client could bring an older state back to the store. */
    public boolean usesBothStorages() {
        return stages.stream().anyMatch(stage -> stage.isStoredIn(StoragePolicy.CLIENT))
                && stages.stream().anyMatch(stage -> stage.isStoredIn(StoragePolicy.SERVER));
    }

    /** The stages of this service whose run is in the store before or after them, or that look for it there. */
    List<Stage> stagesWithServerSideStorage() {
        return stages.stream()
                .filter(Stage::ownedByThisService)
                .filter(stage -> stage.isStoredIn(StoragePolicy.SERVER)
                        || stage.findsRunByLookup(true)
                        || stages.stream()
                                .anyMatch(before -> before.isStoredIn(StoragePolicy.SERVER) && connects(before, stage)))
                .toList();
    }

    public boolean hasPredecessor(Stage stage) {
        return connectors.stream().anyMatch(connector -> connector.toStageId() == stage.id());
    }

    public List<Stage> successors(Stage stage) {
        return stages.stream().filter(next -> connects(stage, next)).toList();
    }
}
