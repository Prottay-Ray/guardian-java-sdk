package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks a request against the version for new runs. */
record NewRuns(Map<String, ?> request, StageMatcher matcher, StageLocks locks, RunOwners owners, Instant now) {

    /** Starts a run, or says why the request has none. Empty when nothing protects the request. */
    Optional<FlowResult> startOr(Flow flow, Problem problem) {
        return start(flow).or(() -> missingRun(flow, problem));
    }

    /** Starts a run when there is none to continue. Any other problem with the run is the result. */
    Optional<FlowResult> insteadOf(Flow flow, RunLockException exception, @Nullable Stage stage) {
        return exception.isWithoutRun()
                ? startOr(flow, exception.problem())
                : Optional.of(StageLocks.cannotLock(flow, exception, stage));
    }

    /** Starts a run when the request is the first stage. */
    Optional<FlowResult> start(Flow flow) {
        FlowResult result = firstStage(flow).orElse(null);
        try {
            return result == null ? Optional.empty() : Optional.of(locks.lock(result));
        } catch (RunLockException exception) {
            return Optional.of(StageLocks.cannotLock(flow, exception, result.stage()))
                    .map(refused -> decided(flow, refused));
        }
    }

    /** Checks the first stage, without a lock. */
    Optional<FlowResult> firstStage(Flow flow) {
        FlowVersion version = flow.versionForNewRuns(now).orElse(null);
        if (version == null) {
            return Optional.empty();
        }
        StageMatcher.Matches matches = matcher.find(version);
        if (matches.error() != null) {
            return matcherFailed(flow, matches.error()).map(refused -> decided(flow, refused));
        }
        return matches.stages().stream()
                .filter(Stage::startsRun)
                .findFirst()
                .map(stage -> new StageCheck(request, now)
                        .check(
                                flow,
                                StageExecution.first(
                                        version, stage, owners.caller().owner())));
    }

    /** Empty when the request is no stage of the version for new runs. Then nothing protects it any more. */
    private Optional<FlowResult> missingRun(Flow flow, Problem problem) {
        return withoutFittingRun(
                flow,
                problem,
                flow.versionForNewRuns(now).filter(FlowVersion::sharesRequests).isPresent());
    }

    /** The same for a request with a run in which it is no stage. A flow with a run never leaves it to another one. */
    Optional<FlowResult> unfitRun(Flow flow, Problem problem) {
        return withoutFittingRun(flow, problem, false);
    }

    private Optional<FlowResult> withoutFittingRun(Flow flow, Problem problem, boolean isShared) {
        FlowVersion version = flow.versionForNewRuns(now).orElse(null);
        return version == null
                ? uncheckable(flow)
                : matcher.find(version).stages().stream()
                        .findFirst()
                        .map(stage -> FlowResult.missingRun(flow, problem, stage, isShared)
                                .forNewRuns(version));
    }

    /** Empty when the request is no stage, as far as this instance knows. */
    private Optional<FlowResult> uncheckable(Flow flow) {
        StageMatcher.Uncheckable found = matcher.findUncheckable(flow.uncheckableStages(now));
        if (found.error() != null) {
            return matcherFailed(flow, found.error());
        }
        return Optional.ofNullable(found.stage()).map(stage -> FlowResult.uncheckable(flow, stage));
    }

    private FlowResult decided(Flow flow, FlowResult result) {
        return flow.versionForNewRuns(now).map(result::forNewRuns).orElse(result);
    }

    static Optional<FlowResult> matcherFailed(Flow flow, ExpressionException error) {
        return flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY
                ? Optional.empty()
                : Optional.of(FlowResult.withoutRun(flow, StageCheck.verdictFor(error), matcherProblem(error), null));
    }

    static Problem matcherProblem(ExpressionException error) {
        return new Problem(Rule.MATCHER, "a request matcher failed. " + error.getMessage());
    }
}
