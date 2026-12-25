package io.github.prottayray.guardian.core.internal.key;

/** A text is not a key. The message continues a sentence that begins with its name. */
public final class InvalidKeyException extends Exception {

    private static final long serialVersionUID = 1L;

    InvalidKeyException(String message) {
        super(message);
    }

    InvalidKeyException(String message, Throwable cause) {
        super(message, cause);
    }
}
