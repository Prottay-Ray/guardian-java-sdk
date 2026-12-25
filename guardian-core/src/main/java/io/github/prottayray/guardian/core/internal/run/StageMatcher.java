package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Finds the stages of this service that a request can be. Versions often share matchers, so each runs only once. */
final class StageMatcher {

    private final Map<String, ?> variables;
    private final Map<String, Result> results = new HashMap<>();

    StageMatcher(Map<String, ?> variables) {
        this.variables = variables;
    }

    Matches find(FlowVersion version) {
        List<Stage> stages = new ArrayList<>();
        ExpressionException error = null;
        for (Stage stage : version.stages()) {
            if (stage.ownedByThisService()) {
                Result result = match(stage.identifier().requestMatcher());
                if (result.matches()) {
                    stages.add(stage);
                }
                error = error == null ? result.error() : error;
            }
        }
        return new Matches(stages, error);
    }

    private Result match(Expression matcher) {
        return results.computeIfAbsent(matcher.toString(), source -> {
            try {
                return new Result(Boolean.TRUE.equals(matcher.evaluate(variables)), null);
            } catch (ExpressionException exception) {
                return new Result(false, exception);
            }
        });
    }

    private record Result(boolean matches, @Nullable ExpressionException error) {}

    /**
     * The stages of one version that a request can be.
     *
     * @param error the first matcher that failed, or null
     */
    record Matches(List<Stage> stages, @Nullable ExpressionException error) {

        boolean isEmpty() {
            return stages.isEmpty() && error == null;
        }
    }
}
