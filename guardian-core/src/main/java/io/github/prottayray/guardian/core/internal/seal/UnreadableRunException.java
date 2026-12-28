package io.github.prottayray.guardian.core.internal.seal;

// The message continues a sentence, and never contains the cookie.
public final class UnreadableRunException extends Exception {

    private static final long serialVersionUID = 1L;

    public UnreadableRunException(String message) {
        super(message);
    }
}
