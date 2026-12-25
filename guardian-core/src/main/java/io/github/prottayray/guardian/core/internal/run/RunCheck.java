package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks what a request may do with a run that was found. */
record RunCheck(Map<String, ?> request, NewRuns newRuns, RunOwners owners) {

    /** What the request can do with a run that its caller can have. */
    StageCandidates candidates(FlowVersion version, Run run, @Nullable RunLock lock, boolean isLookedUp) {
        return new StageCandidates(version, run, lock, owners.after(run, isLookedUp), isLookedUp);
    }

    /** Checks a run that is locked, and ends the lock when nobody needs it any more. */
    Optional<FlowResult> checkLocked(Flow flow, StageCandidates candidates, List<Stage> stages, RunLock lock) {
        Optional<FlowResult> result = Optional.empty();
        try {
            result = check(flow, candidates, stages, lock.now());
            return result;
        } finally {
            // Also after a defect, and when the request starts another run instead.
            if (!lock.equals(result.map(FlowResult::lock).orElse(null))) {
                lock.release();
            }
        }
    }

    /** Checks a run at a point in time. Empty when no stage is possible with it at all. */
    Optional<FlowResult> check(Flow flow, StageCandidates candidates, List<Stage> stages, Instant time) {
        StageCheck stageCheck = new StageCheck(request, time);
        List<StageExecution> executions = candidates.inOrder(stages);
        // Evaluated one after another, until one is allowed.
        return executions.stream()
                .map(execution -> stageCheck.check(flow, execution))
                .filter(result -> result.verdict() == Verdict.ALLOWED)
                .findFirst()
                .or(() -> newRuns.firstStage(flow))
                .or(() -> executions.stream().findFirst().map(execution -> stageCheck.check(flow, execution)));
    }
}
