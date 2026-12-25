package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;

/** The application needs a configuration to start, but none could be loaded. */
final class ConfigurationStartupException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ConfigurationLoadException.Reason reason;

    ConfigurationStartupException(ConfigurationLoadException cause) {
        super("The first Guardian configuration cannot be loaded. " + cause.getMessage(), cause);
        this.reason = cause.getReason();
    }

    ConfigurationLoadException.Reason getReason() {
        return reason;
    }
}
