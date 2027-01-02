package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.util.List;
import org.jspecify.annotations.Nullable;

// The thread of the request calls it, so it must not wait.
public interface DecisionListener {

    // Another flow can still block the request.
    default void allowed(FlowResult result) {}

    // A flow blocks a request, or would block it if it were enforced.
    default void refused(FlowResult result) {}

    // failed says why the stage does not count, and is null when it is done.
    default void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {}

    // The application handled a stage, but its run could not be saved.
    default void unsaved(Flow flow, StageExecution execution) {}

    // A defect in Guardian came before it was known whether the request belongs to a flow, so the request passed.
    default void unchecked() {}

    // A listener that throws an exception harms neither the request nor the others.
    static DecisionListener all(List<DecisionListener> listeners) {
        return new DecisionListeners(listeners);
    }
}
