package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.util.Optional;

// Nobody knows which stage a request is when a request matcher fails.
final class MatcherFailure {

    private MatcherFailure() {}

    // Empty when the flow checks nothing.
    static Optional<FlowResult> refuse(Flow flow, ExpressionException error) {
        return flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY
                ? Optional.empty()
                : Optional.of(FlowResult.withoutRun(flow, StageCheck.verdictFor(error), problem(error), null));
    }

    static Problem problem(ExpressionException error) {
        return new Problem(Rule.MATCHER, "a request matcher failed. " + error.getMessage());
    }
}
