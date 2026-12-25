package io.github.prottayray.guardian.core.internal.client;

/** The configuration could not be loaded. The message says what happened and contains no secret. */
public final class ConfigurationLoadException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    public ConfigurationLoadException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public ConfigurationLoadException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }

    public enum Reason {
        /** No connection, or it ended before the answer was complete. */
        UNREACHABLE(true),
        TIMEOUT(true),
        /** The server, or a proxy before it, reports a problem of its own. */
        UNAVAILABLE(true),
        /** Something was published while the versions were loaded, several times in a row. */
        SETTINGS_CHANGED(true),
        /** The server does not accept the credential, the signature or the time. */
        REJECTED(false),
        /** Something answers at this address, but it is not the SDK interface of guardian-server. */
        WRONG_ADDRESS(false),
        /** The server uses a contract that this SDK does not know. */
        UNSUPPORTED_CONTRACT(false),
        INVALID_ANSWER(false),
        /** Guardian itself failed unexpectedly. */
        DEFECT(false);

        private final boolean temporary;

        Reason(boolean temporary) {
            this.temporary = temporary;
        }

        /** Whether the same request can succeed a moment later. */
        public boolean isTemporary() {
            return temporary;
        }
    }
}
