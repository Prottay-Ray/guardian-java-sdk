package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import org.jspecify.annotations.Nullable;

/** Locks the runs that a request brings to Redis. */
record StageLocks(RunStore store) {

    /** Adds the lock when the stage needs one. A request that is refused anyway writes nothing. */
    FlowResult lock(FlowResult result) throws RunLockException {
        StageExecution execution = result.execution();
        if (execution == null || result.isRefused() || !execution.needsLock()) {
            return result;
        }
        long flowId = result.flow().id();
        Run run = execution.before();
        return result.with(run == null ? store.start(flowId) : store.enter(flowId, run));
    }

    static FlowResult cannotLock(Flow flow, RunLockException exception, @Nullable Stage stage) {
        return FlowResult.withoutRun(flow, exception.verdict(), String.valueOf(exception.getMessage()), stage);
    }
}
