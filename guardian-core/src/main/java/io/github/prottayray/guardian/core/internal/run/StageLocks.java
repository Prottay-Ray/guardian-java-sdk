package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import org.jspecify.annotations.Nullable;

final class StageLocks {

    private final RunStore store;

    StageLocks(RunStore store) {
        this.store = store;
    }

    // A request that is refused anyway writes nothing.
    FlowResult lock(FlowResult result) throws RunLockException {
        StageExecution execution = result.execution();
        if (execution == null || result.isRefused() || !execution.needsLock()) {
            return result;
        }
        long flowId = result.flow().id();
        Run run = execution.before();
        return result.with(run == null ? store.start(flowId) : store.enter(flowId, run));
    }

    static FlowResult cannotLock(Flow flow, RunLockException exception, @Nullable NamedStage stage) {
        return FlowResult.withoutRun(flow, exception.verdict(), exception.problem(), stage);
    }
}
