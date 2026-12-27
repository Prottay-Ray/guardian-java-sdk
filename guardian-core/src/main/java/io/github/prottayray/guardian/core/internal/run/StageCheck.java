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
    private static final Problem BEFORE_ENFORCE = new Problem(
            Rule.BEFORE_ENFORCE,
            "before the flow was enforced, its run broke a rule in MONITOR or moved on in CONTEXT_ONLY, where nothing is"
                    + " checked. The user has to start the flow again");

    private final Map<String, ?> request;
    private final Instant now;

    StageCheck(Map<String, ?> request, Instant now) {
        this.request = request;
        this.now = now;
    }

    FlowResult check(Flow flow, StageExecution execution) {
        if (flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY) {
            // Nobody knows whether this request keeps the rules, so the run must not count when they are enforced.
            return FlowResult.allowed(flow, execution.deviating());
        }
        Run run = execution.before();
        if (run != null && run.deviated() && flow.enforcementMode() == EnforcementMode.ENFORCE) {
            return FlowResult.broken(flow, Verdict.VIOLATION, BEFORE_ENFORCE, execution);
        }
        Optional<Problem> problem = run == null
                ? Optional.empty()
                : StageOrder.findProblem(execution.version(), run, execution.stage(), now);
        if (problem.isPresent()) {
            return FlowResult.broken(flow, Verdict.VIOLATION, problem.get(), execution);
        }
        try {
            return findFailedPart(execution)
                    .map(part -> FlowResult.broken(
                            flow,
                            Verdict.VIOLATION,
                            new Problem(Rule.REQUEST_CHECK, CHECK_FAILED + ". It is not true that " + part),
                            execution))
                    .orElseGet(() -> FlowResult.allowed(flow, execution));
        } catch (ExpressionException exception) {
            return FlowResult.broken(
                    flow,
                    verdictFor(exception),
                    new Problem(Rule.REQUEST_CHECK, CHECK_FAILED + ". " + exception.getMessage()),
                    execution);
        }
    }

    private Optional<String> findFailedPart(StageExecution execution) throws ExpressionException {
        Expression validator = execution.stage().validator().requestValidator();
        return validator == null
                ? Optional.empty()
                : validator.findFailedPart(Map.of("request", request, "context", execution.context()));
    }

    static Verdict verdictFor(ExpressionException exception) {
        return exception.isBodyTooLarge() ? Verdict.BODY_TOO_LARGE : Verdict.VIOLATION;
    }
}
