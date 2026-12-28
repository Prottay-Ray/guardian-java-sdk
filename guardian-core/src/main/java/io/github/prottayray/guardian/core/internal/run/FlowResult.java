package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.configuration.UncheckableStage;
import org.jspecify.annotations.Nullable;

/*
 * problem: what is wrong. Null when the request is allowed
 * stage: the stage that the request is, null when this is not certain
 * version: null when nobody knows the version of its run, or when there is no run and this instance can use no version
 *     for new ones
 * execution: null when the request changes no run
 * isShared: whether another flow can allow the request instead, because this one has no run for it and shares its
 *     requests
 */
public record FlowResult(
        Flow flow,
        Verdict verdict,
        @Nullable Problem problem,
        @Nullable NamedStage stage,
        @Nullable DecidingVersion version,
        @Nullable StageExecution execution,
        boolean isShared) {

    static FlowResult allowed(Flow flow, StageExecution execution) {
        return new FlowResult(
                flow,
                Verdict.ALLOWED,
                null,
                execution.stage(),
                new DecidingVersion(execution.version().number(), true),
                execution,
                false);
    }

    static FlowResult broken(Flow flow, Verdict verdict, Problem problem, StageExecution execution) {
        return new FlowResult(
                flow,
                verdict,
                problem,
                execution.stage(),
                new DecidingVersion(execution.version().number(), true),
                execution.deviating(),
                false);
    }

    // Without an execution, because no run can follow what happens.
    static FlowResult withoutRun(Flow flow, Verdict verdict, Problem problem, @Nullable NamedStage stage) {
        return new FlowResult(flow, verdict, problem, stage, null, null, false);
    }

    static FlowResult missingRun(Flow flow, Problem problem, NamedStage stage, boolean isShared) {
        Verdict verdict = problem.rule() == Rule.OUTDATED ? Verdict.RUN_OUTDATED : Verdict.RUN_NOT_FOUND;
        return new FlowResult(flow, verdict, problem, stage, null, null, isShared);
    }

    public static FlowResult unavailable(Flow flow, String problem) {
        return withoutRun(flow, Verdict.UNAVAILABLE, new Problem(Rule.UNAVAILABLE, problem), null);
    }

    // The request is this stage, but this instance cannot use a version that has its rules.
    static FlowResult uncheckable(Flow flow, UncheckableStage stage) {
        return withoutRun(
                flow,
                Verdict.UNAVAILABLE,
                new Problem(
                        Rule.VERSION,
                        "this application can use no version of the flow. The log has an error with the reason"),
                stage);
    }

    // The same for a run with a version that this instance has but cannot use, so asking for it again does not help.
    static FlowResult unusable(Flow flow, long versionNumber) {
        return withoutRun(
                        flow,
                        Verdict.UNAVAILABLE,
                        new Problem(
                                Rule.VERSION,
                                "this application cannot use the version of its run. The log has an error with the"
                                        + " reason"),
                        null)
                .ofVersion(versionNumber);
    }

    FlowResult ofVersion(long number) {
        return versionOfRun() != null ? this : with(new DecidingVersion(number, true));
    }

    // The request has no run that it can continue, so the version for new runs decided.
    FlowResult forNewRuns(FlowVersion newRuns) {
        return with(new DecidingVersion(newRuns.number(), false));
    }

    private FlowResult with(DecidingVersion newVersion) {
        return new FlowResult(flow, verdict, problem, stage, newVersion, execution, isShared);
    }

    // Null when there is no run, or when nobody knows its version.
    public @Nullable Long versionOfRun() {
        return version != null && version.isOfRun() ? version.number() : null;
    }

    public @Nullable Long versionNumber() {
        return version == null ? null : version.number();
    }

    // Whether loading the flows again at once can help.
    public boolean canPassWithRefresh() {
        return verdict == Verdict.UNAVAILABLE && (problem == null || problem.rule() != Rule.VERSION);
    }

    // The caller must not learn what is wrong with a run that a lookup found. The log still says it.
    FlowResult withoutHints() {
        return execution == null || !execution.isLookedUp() || verdict == Verdict.ALLOWED
                ? this
                : new FlowResult(flow, Verdict.LOOKUP_REFUSED, problem, stage, version, execution, false);
    }

    FlowResult with(RunLock lock) {
        return new FlowResult(
                flow, verdict, problem, stage, version, execution == null ? null : execution.with(lock), isShared);
    }

    public @Nullable RunLock lock() {
        return execution == null ? null : execution.lock();
    }

    boolean isRefused() {
        return isEnforced() && verdict != Verdict.ALLOWED;
    }

    public boolean isEnforced() {
        return flow.enforcementMode() == EnforcementMode.ENFORCE;
    }

    /*
     * Whether a request passes that has no run of the other flow. Only a run from before counts, because anybody can
     * start one.
     */
    boolean standsInFor(FlowResult other) {
        return other.isShared && other.flow.projectId() == flow.projectId() && allowsRunFromBefore();
    }

    private boolean allowsRunFromBefore() {
        return isEnforced() && verdict == Verdict.ALLOWED && execution != null && execution.before() != null;
    }
}
