package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.CelErrorCode;
import dev.cel.runtime.CelEvaluationException;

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

    // The message of CEL can contain values of the request, so its exception is not kept as the cause.
    static ExpressionException of(CelEvaluationException exception, String part) {
        String place = " in " + part;
        Throwable cause = exception;
        while (cause != null && !(cause instanceof UnreadableValueException)) {
            cause = cause.getCause();
        }
        if (cause instanceof UnreadableValueException unreadable) {
            return unreadable.problem() == UnreadableValueException.Problem.TOO_LARGE
                    ? bodyTooLarge()
                    : new ExpressionException(
                            "The expression reads a path, a body or a number that cannot be read" + place);
        }
        return new ExpressionException(
                exception.getErrorCode() == CelErrorCode.OVERLOAD_NOT_FOUND
                        ? "The expression uses a value of the wrong type" + place
                                + ". Mostly it compares or joins a text"
                                + " and a number. string() makes a text of a number, as in string(context.tripId)"
                        : "The expression failed with " + exception.getErrorCode() + place);
    }
}
