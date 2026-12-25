package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import java.util.Map;

/** A compiled expression. Threads can share it. */
public final class Expression {

    private final String source;
    private final CelRuntime.Program program;

    Expression(String source, CelRuntime.Program program) {
        this.source = source;
        this.program = program;
    }

    /**
     * Evaluates the expression.
     *
     * @param variables a value for every variable of the {@link ExpressionKind}
     */
    // The message of CEL can contain values of the request, so its exception is not kept as the cause.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public Object evaluate(Map<String, ?> variables) throws ExpressionException {
        try {
            return program.eval(variables);
        } catch (CelEvaluationException exception) {
            throw new ExpressionException("The expression failed with " + exception.getErrorCode());
        }
    }

    @Override
    public String toString() {
        return source;
    }
}
