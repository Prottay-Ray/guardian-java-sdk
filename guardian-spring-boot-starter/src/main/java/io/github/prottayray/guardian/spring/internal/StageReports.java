package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.core.internal.state.InstanceReporter;
import org.jspecify.annotations.Nullable;

/** Tells the report to guardian-server which stages the application has handled. */
public final class StageReports implements DecisionListener {

    // Null in a test, which has no guardian-server.
    private volatile @Nullable InstanceReporter reporter;

    public void sendTo(InstanceReporter newReporter) {
        reporter = newReporter;
    }

    @Override
    public void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {
        InstanceReporter known = reporter;
        if (failed == null && known != null) {
            known.stageDone(execution.stage());
        }
    }
}
