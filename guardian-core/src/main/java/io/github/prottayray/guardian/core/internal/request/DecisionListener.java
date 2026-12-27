package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Hears what flows say about requests. The thread of the request calls it, so it must not wait. */
public interface DecisionListener {

    /** A flow lets a request through. Another flow can still block it. */
    default void allowed(FlowResult result) {}

    /** A flow blocks a request, or would block it if it were enforced. */
    default void refused(FlowResult result) {}

    /**
     * The application handled a stage.
     *
     * @param failed why the stage does not count, null when it is done
     */
    default void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {}

    /** The application handled a stage, but its run could not be saved. */
    default void unsaved(Flow flow, StageExecution execution) {}

    /** Tells several listeners. One that throws an exception harms neither the request nor the others. */
    static DecisionListener all(List<DecisionListener> listeners) {
        return new DecisionListeners(listeners);
    }
}
