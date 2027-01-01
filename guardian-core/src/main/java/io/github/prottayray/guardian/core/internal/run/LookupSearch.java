package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

// Asks the store for the run of a lookup. What goes wrong never shows whether a value exists.
final class LookupSearch {

    private static final UUID NO_VERSION = new UUID(0, 0);

    private final RunStore store;
    private final RunOwners owners;

    LookupSearch(RunStore store, RunOwners owners) {
        this.store = store;
        this.owners = owners;
    }

    RunLock open(Flow flow, List<LookupQuestion> questions) throws RunLockException {
        Map<UUID, Set<ValueGroup>> wanted = new HashMap<>();
        questions.stream()
                .filter(question -> !question.groups().isEmpty())
                .forEach(question -> wanted.computeIfAbsent(question.version().id(), id -> new HashSet<>())
                        .addAll(question.groups()));
        if (wanted.isEmpty()) {
            throw notFound(questions.stream()
                    .map(LookupQuestion::error)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .map(error -> "its lookup failed. " + error)
                    .orElse("its lookup returned no values"));
        }
        List<RunReference> found = store.find(wanted);
        // The store is asked for a run in any case. Otherwise the time of the answer shows whether a value exists.
        RunReference reference = found.size() == 1 ? found.get(0) : new RunReference(Run.newId(), NO_VERSION);
        try {
            return store.open(flow.id(), reference, run -> owners.problemWith(flow, run, true));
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

    static RunLockException notFound(String problem) {
        return new RunLockException(Verdict.RUN_NOT_FOUND, problem);
    }
}
