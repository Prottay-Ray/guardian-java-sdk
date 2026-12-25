package io.github.prottayray.guardian.core.internal.configuration;

/** One flow version cannot be used. The others still can. */
final class UnusableVersionException extends Exception {

    private static final long serialVersionUID = 1L;

    UnusableVersionException(String message, Throwable cause) {
        super(message, cause);
    }

    UnusableVersionException(String message) {
        super(message);
    }
}
