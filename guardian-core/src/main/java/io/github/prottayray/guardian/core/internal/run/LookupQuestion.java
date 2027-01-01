package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/*
 * groups: a run that has one of them answers the question
 * error: why the stage cannot look for anything
 */
record LookupQuestion(
        FlowVersion version,
        Stage stage,
        Set<ValueGroup> groups,
        @Nullable String error) {

    // FlowVersionReader refuses a stage with a lookup that has no lookup parameters.
    static LookupQuestion ask(FlowVersion version, Stage stage, Map<String, ?> request) {
        Expression lookup = Objects.requireNonNull(stage.identifier().lookupParams());
        try {
            return new LookupQuestion(version, stage, lookup.evaluateGroups(Map.of("request", request)), null);
        } catch (ExpressionException exception) {
            return new LookupQuestion(version, stage, Set.of(), exception.getMessage());
        }
    }

    boolean isAnsweredBy(Run run) {
        return version.id().equals(run.flowVersionId())
                && !Collections.disjoint(groups, RunIndex.valuesOf(version, run));
    }
}
