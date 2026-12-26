package io.github.prottayray.guardian.core.internal.json;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** What a JSON value has to be, and how to turn it into a Java value. */
@FunctionalInterface
public interface JsonType<T> {

    JsonType<String> TEXT = instanceOf(String.class, "a text");
    JsonType<Long> NUMBER = instanceOf(Long.class, "a 64-bit integer");
    JsonType<Boolean> FLAG = instanceOf(Boolean.class, "true or false");
    JsonType<JsonObject> OBJECT = JsonObject::of;
    JsonType<Instant> TIME = (path, value) -> {
        try {
            return Instant.parse(TEXT.convert(path, value));
        } catch (DateTimeException exception) {
            throw new JsonException(path + " is not a time", exception);
        }
    };

    JsonType<UUID> ID = (path, value) -> {
        String text = TEXT.convert(path, value);
        try {
            UUID id = UUID.fromString(text);
            // Java also reads short forms, and two texts must never be the same ID.
            if (id.toString().equals(text)) {
                return id;
            }
        } catch (IllegalArgumentException exception) {
            throw new JsonException(path + " is not a UUID", exception);
        }
        throw new JsonException(path + " is not a UUID");
    };

    /**
     * Converts a value.
     *
     * @param path where the value is, for the message of an exception
     */
    T convert(String path, Object value) throws JsonException;

    /** A list in which every element has the same type. */
    static <T> JsonType<List<T>> listOf(JsonType<T> elementType) {
        return (path, value) -> {
            List<T> elements = new ArrayList<>();
            for (Object element : instanceOf(List.class, "a list").convert(path, value)) {
                elements.add(elementType.convert(path + "[" + elements.size() + "]", element));
            }
            return List.copyOf(elements);
        };
    }

    /** The name of a constant. */
    static <E extends Enum<E>> JsonType<E> constantOf(Class<E> type) {
        return (path, value) -> {
            String name = TEXT.convert(path, value);
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(name)) {
                    return constant;
                }
            }
            throw new JsonException(path + " has the unknown value " + name);
        };
    }

    private static <T> JsonType<T> instanceOf(Class<T> type, String description) {
        return (path, value) -> {
            if (!type.isInstance(value)) {
                throw new JsonException(path + " is not " + description);
            }
            return type.cast(value);
        };
    }
}
