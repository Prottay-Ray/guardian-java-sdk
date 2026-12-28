package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;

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

    // The best advice first.
    String advice() {
        return advice;
    }
}
