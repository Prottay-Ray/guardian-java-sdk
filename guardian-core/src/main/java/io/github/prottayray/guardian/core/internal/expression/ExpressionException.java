package io.github.prottayray.guardian.core.internal.expression;

/** An expression does not compile, or it failed for the given values. */
public final class ExpressionException extends Exception {

    private static final long serialVersionUID = 1L;

    ExpressionException(String message, Throwable cause) {
        super(message, cause);
    }

    ExpressionException(String message) {
        super(message);
    }
}
