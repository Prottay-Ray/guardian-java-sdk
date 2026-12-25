package io.github.prottayray.guardian.core.internal.json;

/** The text is not valid JSON, or a value is missing or has the wrong type. */
public final class JsonException extends Exception {

    private static final long serialVersionUID = 1L;

    public JsonException(String message) {
        super(message);
    }

    JsonException(String message, Throwable cause) {
        super(message, cause);
    }
}
