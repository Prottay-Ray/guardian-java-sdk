package io.github.prottayray.guardian.spring.boot;

import java.util.List;

/** Properties are missing or wrong. The message lists all of them, and never contains a secret. */
final class InvalidPropertiesException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    InvalidPropertiesException(List<String> problems) {
        super(String.join(System.lineSeparator(), problems));
    }
}
