package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Finds the run of a request by values in the request, such as a payment ID. Anybody can guess such a value, so the
 * answer never shows whether a run has it. Decision 30 has the rules.
 */
record RunLookup(Map<String, ?> request, StageMatcher matcher, RunStore store, StageLocks locks, RunCheck runCheck) {

    private static final UUID NO_VERSION = new UUID(0, 0);

    /**
     * Whether a lookup has to find the run of this request. A version that only waits is no reason to ask the store,
     * unless the run of the client has it, because then it has started elsewhere.
     */
    boolean isNeeded(Flow flow, FoundRun found) {
        return flow.versions().values().stream()
                .filter(version -> !flow.isWaiting(version.id()) || version.id().equals(found.flowVersionId()))
                .anyMatch(version -> !stages(version, found.isNothingSent()).isEmpty());
    }

    /** The stages of a version that a request can be, and that find their run by a lookup. */
    private List<Stage> stages(FlowVersion version, boolean isNothingSent) {
        return matcher.find(version).stages().stream()
                .filter(stage -> stage.findsRunByLookup(isNothingSent))
                .toList();
    }

    /** Finds the run and checks it. Starts a new one instead when the request can do that. */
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
        List<Question> questions = flow.versions().values().stream()
                .flatMap(version -> stages(version, isNothingSent).stream().map(stage -> ask(version, stage)))
                .toList();
        RunLock lock = open(flow, questions);
        Run run = Objects.requireNonNull(lock.run());
        List<Question> answered = questions.stream()
                .filter(question -> question.version().id().equals(run.flowVersionId()))
                .filter(question ->
                        !Collections.disjoint(question.groups(), RunIndex.valuesOf(question.version(), run)))
                .toList();
        if (answered.isEmpty()) {
            // It moved on after the search.
            lock.release();
            throw notFound("the run that its lookup found does not have the value any more");
        }
        FlowVersion version = answered.get(0).version();
        ExpressionException error = matcher.find(version).error();
        if (error != null) {
            // As with a run that the client sent, the version of the run decides. Another stage may be meant, so no
            // stage is certain.
            lock.release();
            return runCheck.newRuns()
                    .start(flow)
                    .or(() -> Optional.of(
                            FlowResult.withoutRun(flow, Verdict.LOOKUP_REFUSED, NewRuns.matcherProblem(error), null)
                                    .ofVersion(version.number())));
        }
        StageCandidates candidates = runCheck.candidates(version, run, lock, true);
        List<Stage> stages = answered.stream().map(Question::stage).toList();
        Optional<FlowResult> result = runCheck.checkLocked(flow, candidates, stages, lock);
        return result.isEmpty() ? result : Optional.of(locks.lock(result.get().withoutHints()));
    }

    private Question ask(FlowVersion version, Stage stage) {
        Expression lookup = Objects.requireNonNull(stage.identifier().lookupParams());
        try {
            return new Question(version, stage, lookup.evaluateGroups(Map.of("request", request)), null);
        } catch (ExpressionException exception) {
            return new Question(version, stage, Set.of(), exception.getMessage());
        }
    }

    private RunLock open(Flow flow, List<Question> questions) throws RunLockException {
        Map<UUID, Set<ValueGroup>> wanted = new HashMap<>();
        questions.stream()
                .filter(question -> !question.groups().isEmpty())
                .forEach(question -> wanted.computeIfAbsent(question.version().id(), id -> new HashSet<>())
                        .addAll(question.groups()));
        if (wanted.isEmpty()) {
            throw notFound(questions.stream()
                    .map(Question::error)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .map(error -> "its lookup failed. " + error)
                    .orElse("its lookup returned no values"));
        }
        List<RunReference> found = store.find(wanted);
        // The store is asked for a run in any case. Otherwise the time of the answer shows whether a value exists.
        RunReference reference = found.size() == 1 ? found.get(0) : new RunReference(Run.newId(), NO_VERSION);
        try {
            return store.open(flow.id(), reference, run -> runCheck.owners().problemWith(flow, run, true));
        } catch (RunLockException exception) {
            throw withoutHints(exception, found);
        }
    }

    private static RunLockException withoutHints(RunLockException exception, List<RunReference> found) {
        if (exception.problem().rule() == Rule.OWNER) {
            // It looks like no run already.
            return exception;
        }
        Verdict verdict = exception.verdict() == Verdict.BUSY ? Verdict.LOOKUP_REFUSED : exception.verdict();
        String problem = verdict == Verdict.RUN_NOT_FOUND ? describe(found) : exception.getMessage();
        return new RunLockException(verdict, String.valueOf(problem), exception);
    }

    private static String describe(List<RunReference> found) {
        return switch (found.size()) {
            case 0 -> "its lookup found no run";
            case 1 -> "the run that its lookup found has ended or expired";
            default ->
                "its lookup found more than one run, and Guardian never guesses. Look for a value that is new for"
                        + " every run, such as the ID of a payment";
        };
    }

    private static RunLockException notFound(String problem) {
        return new RunLockException(Verdict.RUN_NOT_FOUND, problem);
    }

    /**
     * What a stage looks for.
     *
     * @param error why it cannot look for anything, or null
     */
    private record Question(
            FlowVersion version,
            Stage stage,
            Set<ValueGroup> groups,
            @Nullable String error) {}
}
