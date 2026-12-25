package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException.Problem;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

/** Reads a body as Spring reads it for the handler. */
final class JsonBody {

    private JsonBody() {}

    /**
     * Returns the JSON value, or an empty map for an empty body.
     *
     * @throws UnreadableValueException when it is anything else
     */
    static @Nullable Object read(byte[] body, @Nullable String contentType) {
        if (body.length == 0) {
            return Map.of();
        }
        MediaType type = parse(contentType);
        if (type == null || !isJson(type)) {
            throw new UnreadableValueException(Problem.INVALID);
        }
        try {
            return JsonReader.read(toUnicode(body, type.getCharset()));
        } catch (JsonException exception) {
            throw new UnreadableValueException(Problem.INVALID, exception);
        }
    }

    private static boolean isJson(MediaType type) {
        return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(type)
                || new MediaType("application", "*+json").includes(type);
    }

    static @Nullable MediaType parse(@Nullable String contentType) {
        try {
            return contentType == null ? null : MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException exception) {
            return null;
        }
    }

    // Like Spring: the parser finds out which Unicode encoding it is, and everything else needs the charset.
    private static byte[] toUnicode(byte[] body, @Nullable Charset charset) {
        boolean isUnicode =
                charset == null || charset.name().startsWith("UTF-") || StandardCharsets.US_ASCII.equals(charset);
        return isUnicode ? body : new String(body, charset).getBytes(StandardCharsets.UTF_8);
    }
}
