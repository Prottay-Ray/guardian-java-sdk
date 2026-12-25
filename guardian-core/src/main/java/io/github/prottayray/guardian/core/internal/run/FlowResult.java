package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import org.jspecify.annotations.Nullable;

/**
 * What one flow says about a request that belongs to it.
 *
 * @param problem what is wrong. Null when the request is allowed
 * @param stage the stage that the request is, null when this is not certain
 * @param execution null when the request changes no run
 */
public record FlowResult(
        Flow flow,
        Verdict verdict,
        @Nullable Problem problem,
        @Nullable Stage stage,
        @Nullable StageExecution execution) {

    static FlowResult allowed(Flow flow, StageExecution execution) {
        return new FlowResult(flow, Verdict.ALLOWED, null, execution.stage(), execution);
    }

    static FlowResult broken(Flow flow, Verdict verdict, Problem problem, StageExecution execution) {
        return new FlowResult(flow, verdict, problem, execution.stage(), execution.deviating());
    }

    /** Without an execution, because no run can follow what happens. */
    static FlowResult withoutRun(Flow flow, Verdict verdict, Problem problem, @Nullable Stage stage) {
        return new FlowResult(flow, verdict, problem, stage, null);
    }

    public static FlowResult unavailable(Flow flow, String problem) {
        return withoutRun(flow, Verdict.UNAVAILABLE, new Problem(Rule.UNAVAILABLE, problem), null);
    }

    /** Hides from the caller what is wrong with a run that a lookup found. The log still says it. */
    FlowResult withoutHints() {
        return execution == null || !execution.isLookedUp() || verdict == Verdict.ALLOWED
                ? this
                : new FlowResult(flow, Verdict.LOOKUP_REFUSED, problem, stage, execution);
    }

    FlowResult with(RunLock lock) {
        return new FlowResult(flow, verdict, problem, stage, execution == null ? null : execution.with(lock));
    }

    /** The lock of the run, null when it has none. */
    public @Nullable RunLock lock() {
        return execution == null ? null : execution.lock();
    }

    /** Whether this flow alone is a reason to block the request. */
    boolean isRefused() {
        return isEnforced() && verdict != Verdict.ALLOWED;
    }

    public boolean isEnforced() {
        return flow.enforcementMode() == EnforcementMode.ENFORCE;
    }

    boolean isMissingRun() {
        return verdict == Verdict.RUN_NOT_FOUND;
    }
}
