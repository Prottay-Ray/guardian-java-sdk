package io.github.prottayray.guardian.core.internal.run;

import java.io.Serial;

/** The application cannot say who sent a request. The message is for the log, so it must not contain a name. */
public final class UnknownCallerException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnknownCallerException(String message) {
        super(message);
    }
}
