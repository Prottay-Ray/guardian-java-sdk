package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/*
 * Finds the run of a request by values in the request, such as a payment ID. Anybody can guess such a value, so the
 * answer never shows whether a run has it. Decision 30 has the rules.
 */
final class RunLookup {

    private final Map<String, ?> request;
    private final StageMatcher matcher;
    private final LookupSearch search;
    private final StageLocks locks;
    private final RunCheck runCheck;

    RunLookup(Map<String, ?> request, StageMatcher matcher, RunStore store, StageLocks locks, RunCheck runCheck) {
        this.request = request;
        this.matcher = matcher;
        this.search = new LookupSearch(store, runCheck.owners());
        this.locks = locks;
        this.runCheck = runCheck;
    }

    /*
     * A version that only waits is no reason to ask the store, unless the run of the client has it, because then it has
     * started elsewhere.
     */
    boolean isNeeded(Flow flow, FoundRun found) {
        return flow.versions().values().stream()
                .filter(version -> !flow.isWaiting(version.id()) || version.id().equals(found.flowVersionId()))
                .anyMatch(version -> !stages(version, found.isNothingSent()).isEmpty());
    }

    private List<Stage> stages(FlowVersion version, boolean isNothingSent) {
        return matcher.find(version).stages().stream()
                .filter(stage -> stage.findsRunByLookup(isNothingSent))
                .toList();
    }

    // Starts a new run instead when the request can do that.
    Optional<FlowResult> check(Flow flow, boolean isNothingSent) {
        NewRuns newRuns = runCheck.newRuns();
        try {
            return find(flow, isNothingSent)
                    .or(() -> newRuns.unfitRun(
                            flow, new Problem(Rule.RUN, "no stage is possible with the run that its lookup found")));
        } catch (RunLockException exception) {
            return newRuns.insteadOf(flow, exception, null);
        }
    }

    private Optional<FlowResult> find(Flow flow, boolean isNothingSent) throws RunLockException {
        List<LookupQuestion> questions = flow.versions().values().stream()
                .flatMap(version -> stages(version, isNothingSent).stream()
                        .map(stage -> LookupQuestion.ask(version, stage, request)))
                .toList();
        RunLock lock = search.open(flow, questions);
        Run run = Objects.requireNonNull(lock.run());
        List<LookupQuestion> answered = questions.stream()
                .filter(question -> question.isAnsweredBy(run))
                .toList();
        if (answered.isEmpty()) {
            // It moved on after the search.
            lock.release();
            throw LookupSearch.notFound("the run that its lookup found does not have the value any more");
        }
        FlowVersion version = answered.get(0).version();
        ExpressionException error = matcher.find(version).error();
        if (error != null) {
            /*
             * As with a run that the client sent, the version of the run decides. Another stage may be meant, so no
             * stage is certain.
             */
            lock.release();
            return runCheck.newRuns()
                    .start(flow)
                    .or(() -> Optional.of(
                            FlowResult.withoutRun(flow, Verdict.LOOKUP_REFUSED, MatcherFailure.problem(error), null)
                                    .ofVersion(version.number())));
        }
        StageCandidates candidates = runCheck.candidates(version, run, lock, true);
        List<Stage> stages = answered.stream().map(LookupQuestion::stage).toList();
        Optional<FlowResult> result = runCheck.checkLocked(flow, candidates, stages, lock);
        return result.isEmpty() ? result : Optional.of(locks.lock(result.get().withoutHints()));
    }
}
