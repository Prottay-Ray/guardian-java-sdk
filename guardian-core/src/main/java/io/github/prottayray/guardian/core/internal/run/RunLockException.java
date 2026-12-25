package io.github.prottayray.guardian.core.internal.run;

import java.io.Serial;

/** A run in Redis cannot be used now. The message is only for the log and continues the name of a stage. */
public final class RunLockException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Verdict verdict;

    public RunLockException(Verdict verdict, String message) {
        super(message);
        this.verdict = verdict;
    }

    public RunLockException(Verdict verdict, String message, Throwable cause) {
        super(message, cause);
        this.verdict = verdict;
    }

    Problem problem() {
        Rule rule = switch (verdict) {
            case RUN_NOT_FOUND -> Rule.RUN;
            case BUSY, LOOKUP_REFUSED -> Rule.BUSY;
            default -> Rule.UNAVAILABLE;
        };
        return new Problem(rule, String.valueOf(getMessage()));
    }

    /** What this means for the request. */
    public Verdict verdict() {
        return verdict;
    }
}
