package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Checks the rules of one stage: its order, repetition and timing, and its request check. */
final class StageCheck {

    private static final String CHECK_FAILED = "its request check failed";

    private final Map<String, ?> request;
    private final Instant now;

    StageCheck(Map<String, ?> request, Instant now) {
        this.request = request;
        this.now = now;
    }

    FlowResult check(Flow flow, StageExecution execution) {
        if (flow.enforcementMode() == EnforcementMode.DISABLED) {
            return FlowResult.allowed(flow, execution);
        }
        Run run = execution.before();
        Optional<Problem> problem = run == null
                ? Optional.empty()
                : StageOrder.findProblem(execution.version(), run, execution.stage(), now);
        if (problem.isPresent()) {
            return FlowResult.broken(flow, Verdict.VIOLATION, problem.get(), execution);
        }
        try {
            return passesRequestCheck(execution)
                    ? FlowResult.allowed(flow, execution)
                    : FlowResult.broken(
                            flow, Verdict.VIOLATION, new Problem(Rule.REQUEST_CHECK, CHECK_FAILED), execution);
        } catch (ExpressionException exception) {
            return FlowResult.broken(
                    flow,
                    verdictFor(exception),
                    new Problem(Rule.REQUEST_CHECK, CHECK_FAILED + ". " + exception.getMessage()),
                    execution);
        }
    }

    private boolean passesRequestCheck(StageExecution execution) throws ExpressionException {
        Expression validator = execution.stage().validator().requestValidator();
        return validator == null
                || Boolean.TRUE.equals(validator.evaluate(Map.of("request", request, "context", execution.context())));
    }

    static Verdict verdictFor(ExpressionException exception) {
        return exception.isBodyTooLarge() ? Verdict.BODY_TOO_LARGE : Verdict.VIOLATION;
    }
}
