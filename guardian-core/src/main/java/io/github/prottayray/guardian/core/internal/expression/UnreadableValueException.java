package io.github.prottayray.guardian.core.internal.expression;

public final class UnreadableValueException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Problem problem;

    public UnreadableValueException(Problem problem) {
        super(problem.name());
        this.problem = problem;
    }

    public UnreadableValueException(Problem problem, Throwable cause) {
        super(problem.name(), cause);
        this.problem = problem;
    }

    Problem problem() {
        return problem;
    }

    public enum Problem {
        TOO_LARGE,
        // For example a body that is neither JSON nor a form, or a number beyond 64 bits.
        INVALID
    }
}
