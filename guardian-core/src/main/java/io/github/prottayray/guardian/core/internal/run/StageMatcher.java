package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.UncheckableStage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

// Versions often share matchers, so each runs only once.
final class StageMatcher {

    private static final Result NO_MATCH = new Result(false, null);

    private final Map<String, ?> request;
    private final Map<Expression, Result> results = new IdentityHashMap<>();

    StageMatcher(Map<String, ?> request) {
        this.request = request;
    }

    // Also true when a matcher fails. False for almost every request, so it is fast.
    boolean fitsAny(List<Expression> matchers) {
        // Without a stream, because every request comes here once for each flow.
        for (Expression matcher : matchers) {
            Result result = match(matcher);
            if (result.matches() || result.error() != null) {
                return true;
            }
        }
        return false;
    }

    // Without running a matcher, so also true for many requests that fit none.
    boolean canFitAny(List<Expression> matchers) {
        for (Expression matcher : matchers) {
            if (!matcher.isRuledOut(request)) {
                return true;
            }
        }
        return false;
    }

    Matches find(FlowVersion version) {
        List<Stage> stages = new ArrayList<>();
        ExpressionException error = null;
        for (Stage stage : version.stages()) {
            if (stage.ownedByThisService()) {
                Result result = match(stage.requestMatcher());
                if (result.matches()) {
                    stages.add(stage);
                }
                error = error == null ? result.error() : error;
            }
        }
        return new Matches(stages, error);
    }

    Uncheckable findUncheckable(List<UncheckableStage> stages) {
        UncheckableStage found = null;
        ExpressionException error = null;
        for (UncheckableStage stage : stages) {
            Result result = match(stage.requestMatcher());
            found = found == null && result.matches() ? stage : found;
            error = error == null ? result.error() : error;
        }
        return new Uncheckable(found, error);
    }

    private Result match(Expression matcher) {
        return matcher.isRuledOut(request) ? NO_MATCH : results.computeIfAbsent(matcher, this::evaluate);
    }

    private Result evaluate(Expression matcher) {
        try {
            boolean matches = Boolean.TRUE.equals(matcher.evaluate(Map.of("request", request)));
            if (matches) {
                matcher.matchMemory().remember();
            }
            return new Result(matches, null);
        } catch (ExpressionException exception) {
            return new Result(false, exception);
        }
    }

    private record Result(boolean matches, @Nullable ExpressionException error) {}

    // The first stage that fits, and the first matcher that failed.
    record Uncheckable(
            @Nullable UncheckableStage stage, @Nullable ExpressionException error) {}

    // error is from the first matcher that failed.
    record Matches(List<Stage> stages, @Nullable ExpressionException error) {}
}
