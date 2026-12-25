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

    public List<Stage> successors(Stage stage) {
        return stages.stream().filter(next -> connects(stage, next)).toList();
    }
}
