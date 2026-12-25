package io.github.prottayray.guardian.core.internal.json;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Typed access to a JSON object. Errors name the place, such as {@code stages[2].ttlMs}. */
public final class JsonObject {

    private final String path;
    private final Map<?, ?> values;

    private JsonObject(String path, Map<?, ?> values) {
        this.path = path;
        this.values = values;
    }

    public static JsonObject read(byte[] json) throws JsonException {
        return of("", JsonReader.read(json));
    }

    static JsonObject of(String path, @Nullable Object value) throws JsonException {
        if (value instanceof Map<?, ?> map) {
            return new JsonObject(path, map);
        }
        throw new JsonException((path.isEmpty() ? "The JSON value" : path) + " is not an object");
    }

    public <T> T required(String name, JsonType<T> type) throws JsonException {
        return optional(name, type).orElseThrow(() -> new JsonException(pathOf(name) + " is missing"));
    }

    /** Empty when the value is missing or null. */
    public <T> Optional<T> optional(String name, JsonType<T> type) throws JsonException {
        Object value = values.get(name);
        return value == null ? Optional.empty() : Optional.of(type.convert(pathOf(name), value));
    }

    /** All values, as {@link JsonReader} returns them. */
    public Map<String, Object> values() {
        Map<String, Object> copy = new LinkedHashMap<>();
        values.forEach((name, value) -> copy.put((String) name, value));
        return Collections.unmodifiableMap(copy);
    }

    /** The same object without one of its values. */
    public JsonObject without(String name) {
        Map<Object, Object> others = new LinkedHashMap<>(values);
        others.remove(name);
        return new JsonObject(path, others);
    }

    private String pathOf(String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    /** Two objects are equal when they contain the same values, wherever they are. */
    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof JsonObject object && values.equals(object.values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }
}
