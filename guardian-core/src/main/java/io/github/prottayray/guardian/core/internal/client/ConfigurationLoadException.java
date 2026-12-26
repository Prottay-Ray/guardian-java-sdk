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
        UNREACHABLE(true, Advice.CHECK_ADDRESS),
        TIMEOUT(true, Advice.CHECK_ADDRESS),
        /** The server, or a proxy before it, reports a problem of its own. */
        UNAVAILABLE(true, Advice.LOOK_AT_LOG),
        /** Something was published while the versions were loaded, several times in a row. */
        SETTINGS_CHANGED(true, Advice.LOOK_AT_LOG),
        /** The server does not accept the credential, the signature or the time. */
        REJECTED(false, "The log of guardian-server has the exact reason."),
        /** Something answers at this address, but it is not the SDK interface of guardian-server. */
        WRONG_ADDRESS(
                false, "Set guardian.server-url to the address of guardian-server. The console has another address."),
        /** The server uses a contract that this SDK does not know. */
        UNSUPPORTED_CONTRACT(false, "Use the same version of guardian-server and of this SDK."),
        INVALID_ANSWER(false, Advice.CHECK_VERSIONS),
        /** Guardian itself failed unexpectedly. */
        DEFECT(false, Advice.CHECK_VERSIONS);

        private final boolean temporary;
        private final String advice;

        Reason(boolean temporary, String advice) {
            this.temporary = temporary;
            this.advice = advice;
        }

        /** Whether the same request can succeed a moment later. */
        public boolean isTemporary() {
            return temporary;
        }

        /** What an operator can do, as whole sentences. */
        public String advice() {
            return advice;
        }

        private static final class Advice {

            private static final String CHECK_ADDRESS =
                    "Check that guardian-server is running, that guardian.server-url is its address, and that this"
                            + " application can reach it.";
            private static final String LOOK_AT_LOG = "Look at the log of guardian-server.";
            private static final String CHECK_VERSIONS =
                    "Use the same version of guardian-server and of this SDK, and check that no proxy changes the"
                            + " answer.";
        }
    }
}
