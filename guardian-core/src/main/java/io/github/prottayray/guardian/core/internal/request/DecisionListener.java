package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import org.jspecify.annotations.Nullable;

/** Hears what flows say about requests. */
public interface DecisionListener {

    /** A flow blocks a request, or would block it if it were enforced. */
    void refused(FlowResult result);

    /**
     * The application handled a stage.
     *
     * @param failed why the stage does not count, null when it is done
     */
    void handled(Flow flow, Stage stage, @Nullable Rule failed);
}
