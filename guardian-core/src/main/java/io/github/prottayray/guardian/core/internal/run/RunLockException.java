package io.github.prottayray.guardian.core.internal.run;

import java.io.Serial;

/** A run in the store cannot be used now. The message is only for the log and continues the name of a stage. */
public final class RunLockException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Verdict verdict;
    private final Rule rule;

    public RunLockException(Verdict verdict, String message) {
        super(message);
        this.verdict = verdict;
        this.rule = ruleFor(verdict);
    }

    public RunLockException(Verdict verdict, String message, Throwable cause) {
        super(message, cause);
        this.verdict = verdict;
        this.rule = ruleFor(verdict);
    }

    /** The run exists, but for this request it is as if there was none. */
    public RunLockException(Problem problem) {
        super(problem.text());
        this.verdict = Verdict.RUN_NOT_FOUND;
        this.rule = problem.rule();
    }

    private static Rule ruleFor(Verdict verdict) {
        return switch (verdict) {
            case RUN_NOT_FOUND -> Rule.RUN;
            case RUN_OUTDATED -> Rule.OUTDATED;
            case BUSY, LOOKUP_REFUSED -> Rule.BUSY;
            default -> Rule.UNAVAILABLE;
        };
    }

    Problem problem() {
        return new Problem(rule, String.valueOf(getMessage()));
    }

    /** Whether the request has no run that it could continue. It can start a new one. */
    boolean isWithoutRun() {
        return verdict == Verdict.RUN_NOT_FOUND || verdict == Verdict.RUN_OUTDATED;
    }

    /** What this means for the request. */
    public Verdict verdict() {
        return verdict;
    }
}
