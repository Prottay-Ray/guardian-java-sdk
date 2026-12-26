package io.github.prottayray.guardian.core.internal.configuration;

/** One flow version cannot be used. The others still can. */
final class UnusableVersionException extends Exception {

    private static final long serialVersionUID = 1L;

    private final VersionProblem.Kind kind;

    UnusableVersionException(VersionProblem.Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    UnusableVersionException(VersionProblem.Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    VersionProblem problem() {
        return new VersionProblem(kind, String.valueOf(getMessage()));
    }
}
