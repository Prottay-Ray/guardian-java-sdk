package io.github.prottayray.guardian.core.internal.cookie;

/** A cookie cannot be used. The message continues a sentence, and never contains the cookie. */
final class UnreadableCookieException extends Exception {

    private static final long serialVersionUID = 1L;

    UnreadableCookieException(String message) {
        super(message);
    }
}
