package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Problem;
import io.github.prottayray.guardian.core.internal.run.Rule;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Writes to the log which requests flows refuse. */
public final class DecisionLog implements DecisionListener {

    private static final Logger LOG = LoggerFactory.getLogger(DecisionLog.class);

    // Names and IDs only, because the path and all values can be private.
    @Override
    public void refused(FlowResult result) {
        Stage stage = result.stage();
        Problem problem = result.problem();
        LOG.info(
                "Flow \"{}\" ({}) {} a request for {}: {}",
                result.flow().name(),
                result.flow().id(),
                result.isEnforced() ? "blocked" : "would block",
                stage == null ? "one of its stages" : "stage \"" + stage.name() + "\" (" + stage.id() + ")",
                problem == null ? "" : problem.text());
    }

    @Override
    public void handled(Flow flow, Stage stage, @Nullable Rule failed) {
        // An answer such as a declined payment is a normal one.
    }
}
