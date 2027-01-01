package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/*
 * Calculates by which values lookups find a run. They follow from the run and its version, which never change, so
 * nobody has to store them with the run.
 */
final class RunIndex {

    private static final Logger LOG = LoggerFactory.getLogger(RunIndex.class);

    private RunIndex() {}

    static IndexChange change(FlowVersion version, @Nullable Run before, @Nullable Run after, LimitedLog log) {
        return new IndexChange(version.id(), valuesOf(version, before), valuesOf(version, after, log));
    }

    // Empty when no lookup can find the run.
    static Set<ValueGroup> valuesOf(FlowVersion version, @Nullable Run run) {
        return valuesOf(version, run, null);
    }

    // An expression that fails for a run fails for it every time, so it is reported only when the run is saved.
    private static Set<ValueGroup> valuesOf(FlowVersion version, @Nullable Run run, @Nullable LimitedLog log) {
        if (run == null || !run.isServerSide()) {
            return Set.of();
        }
        Stage stage = version.stage(run.stageKey()).orElse(null);
        Expression index = stage == null ? null : stage.identifier().indexParams();
        if (stage == null || index == null) {
            return Set.of();
        }
        try {
            return index.evaluateGroups(Map.of("context", run.context()));
        } catch (ExpressionException exception) {
            if (log != null) {
                log.write(
                        LOG,
                        Level.WARN,
                        "The index parameters of stage \"" + stage.name()
                                + "\" failed, so no lookup finds the run. Requests of the user still do. "
                                + exception.getMessage());
            }
            return Set.of();
        }
    }
}
