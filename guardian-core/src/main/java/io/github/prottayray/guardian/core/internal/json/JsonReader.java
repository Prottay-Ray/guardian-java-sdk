package io.github.prottayray.guardian.core.internal.json;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonFactoryBuilder;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadFeature;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Reads JSON into maps, lists and simple values.
 *
 * <p>Integers become {@link Long}, because CEL accepts no {@link Integer}. An integer beyond 64 bits stays a
 * {@link java.math.BigInteger}, which every reader rejects when it needs the value.
 */
public final class JsonReader {

    private static final JsonFactory FACTORY = new JsonFactoryBuilder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private JsonReader() {}

    /** Reads exactly one JSON value. */
    // The message of Jackson can contain the text itself, which can be private, so it is not kept as the cause.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public static @Nullable Object read(byte[] json) throws JsonException {
        try (JsonParser parser = FACTORY.createParser(json)) {
            return readSingleValue(parser);
        } catch (JsonProcessingException exception) {
            JsonLocation location = exception.getLocation();
            throw new JsonException(
                    "Invalid JSON at line " + location.getLineNr() + ", column " + location.getColumnNr());
        } catch (IOException exception) {
            throw new UncheckedIOException("Reading from memory failed", exception);
        }
    }

    private static @Nullable Object readSingleValue(JsonParser parser) throws IOException, JsonException {
        if (parser.nextToken() == null) {
            throw new JsonException("The JSON text is empty");
        }
        Object value = readValue(parser);
        if (parser.nextToken() != null) {
            throw new JsonException("There is more text after the JSON value");
        }
        return value;
    }

    private static @Nullable Object readValue(JsonParser parser) throws IOException {
        return switch (parser.currentToken()) {
            case START_OBJECT -> readObject(parser);
            case START_ARRAY -> readArray(parser);
            case VALUE_STRING -> parser.getText();
            case VALUE_NUMBER_INT -> readInteger(parser);
            case VALUE_NUMBER_FLOAT -> parser.getDoubleValue();
            case VALUE_TRUE -> true;
            case VALUE_FALSE -> false;
            default -> null;
        };
    }

    private static Map<String, Object> readObject(JsonParser parser) throws IOException {
        Map<String, Object> values = new LinkedHashMap<>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String name = parser.currentName();
            parser.nextToken();
            values.put(name, readValue(parser));
        }
        return Collections.unmodifiableMap(values);
    }

    private static List<Object> readArray(JsonParser parser) throws IOException {
        List<Object> values = new ArrayList<>();
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            values.add(readValue(parser));
        }
        return Collections.unmodifiableList(values);
    }

    private static Number readInteger(JsonParser parser) throws IOException {
        return parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
                ? parser.getBigIntegerValue()
                : (Number) parser.getLongValue();
    }
}
