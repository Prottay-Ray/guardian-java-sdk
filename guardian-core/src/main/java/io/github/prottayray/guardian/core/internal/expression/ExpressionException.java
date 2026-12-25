package io.github.prottayray.guardian.core.internal.expression;

/** An expression does not compile, or it failed for the given values. */
public final class ExpressionException extends Exception {

    private static final long serialVersionUID = 1L;

    private final boolean bodyTooLarge;

    ExpressionException(String message, Throwable cause) {
        super(message, cause);
        bodyTooLarge = false;
    }

    ExpressionException(String message) {
        this(message, false);
    }

    private ExpressionException(String message, boolean bodyTooLarge) {
        super(message);
        this.bodyTooLarge = bodyTooLarge;
    }

    static ExpressionException bodyTooLarge() {
        return new ExpressionException("The expression reads a body that is too large", true);
    }

    /** Whether it failed only because the body is larger than the limit. */
    public boolean isBodyTooLarge() {
        return bodyTooLarge;
    }
}
