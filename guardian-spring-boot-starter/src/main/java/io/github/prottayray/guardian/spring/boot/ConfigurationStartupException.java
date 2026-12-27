package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;

/** The application needs a configuration to start, but none could be loaded. */
final class ConfigurationStartupException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String advice;

    ConfigurationStartupException(ConfigurationLoadException cause, MissingCopy missingCopy) {
        super(
                "The first Guardian configuration cannot be loaded. " + cause.getMessage() + "\n\n"
                        + missingCopy.description(),
                cause);
        this.advice = cause.getReason().advice() + "\n\n" + missingCopy.advice();
    }

    /** What an operator can do, the best first. */
    String advice() {
        return advice;
    }
}
