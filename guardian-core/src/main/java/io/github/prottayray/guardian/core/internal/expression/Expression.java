package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** A compiled expression. Threads can share it. */
public final class Expression {

    private final String source;
    private final CelRuntime.Program program;
    private final WorkLimit workLimit;
    private final QuickCheck quickCheck;
    private final BodyUse bodyUse;

    Expression(String source, CelRuntime.Program program, WorkLimit workLimit, QuickCheck quickCheck, BodyUse bodyUse) {
        this.source = source;
        this.program = program;
        this.workLimit = workLimit;
        this.quickCheck = quickCheck;
        this.bodyUse = bodyUse;
    }

    /**
     * Whether the method or the path alone already make this condition false. Takes a small part of the time of
     * {@link #evaluate}, which would return false too.
     */
    public boolean isRuledOut(Map<?, ?> request) {
        return quickCheck.isFalse(request);
    }

    /** Reads what the expression needs of the body, for an evaluation after the application has read it. */
    public void readBodyNow(Map<?, ?> request) {
        // All other maps have their values already.
        if (request instanceof BodyUse.Source source) {
            bodyUse.readNow(source);
        }
    }

    /**
     * Evaluates the expression.
     *
     * @param variables a value for every variable of the {@link ExpressionKind}
     */
    public Object evaluate(Map<String, ?> variables) throws ExpressionException {
        Map<String, Object> views = new HashMap<>();
        variables.forEach((name, value) -> views.put(name, ValueView.of(value)));
        WorkLimit.Counter counter = workLimit.newCounter();
        try {
            Object result = program.trace(views, counter);
            requireWithinLimit(counter);
            return result;
        } catch (CelEvaluationException exception) {
            requireWithinLimit(counter);
            throw toException(exception);
        }
    }

    /** Evaluates an expression that returns groups of values. */
    public Set<ValueGroup> evaluateGroups(Map<String, ?> variables) throws ExpressionException {
        return ValueGroup.read(evaluate(variables));
    }

    private static void requireWithinLimit(WorkLimit.Counter counter) throws ExpressionException {
        if (counter.isExceeded()) {
            throw new ExpressionException("The expression needs too much work for a value of this size");
        }
    }

    // The message of CEL can contain values of the request, so its exception is not kept as the cause.
    private static ExpressionException toException(CelEvaluationException exception) {
        Throwable cause = exception;
        while (cause != null && !(cause instanceof UnreadableValueException)) {
            cause = cause.getCause();
        }
        if (cause instanceof UnreadableValueException unreadable) {
            return unreadable.problem() == UnreadableValueException.Problem.TOO_LARGE
                    ? ExpressionException.bodyTooLarge()
                    : new ExpressionException("The expression reads a path, a body or a number that cannot be read");
        }
        return new ExpressionException("The expression failed with " + exception.getErrorCode());
    }

    @Override
    public String toString() {
        return source;
    }
}
