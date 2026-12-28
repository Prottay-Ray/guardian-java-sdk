package io.github.prottayray.guardian.spring.boot;

import java.util.List;

// The message lists all problems, and never contains a secret.
final class InvalidPropertiesException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    InvalidPropertiesException(List<String> problems) {
        super(String.join(System.lineSeparator(), problems));
    }
}
