package io.github.prottayray.guardian.core.internal.request;

import java.lang.invoke.MethodType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Turns values of the application into those that a cookie can keep, and back. A value is turned at once, so that it
 * looks the same in this request and in the next one.
 */
public final class ContextValues {

    private static final int MAX_DEPTH = 20;

    private ContextValues() {}

    /**
     * Returns a copy that only contains texts, booleans, 64-bit integers, doubles, lists and maps.
     *
     * @throws IllegalArgumentException when something else is in it. The message never contains a value
     */
    public static Object toStored(String key, @Nullable Object value) {
        return toStored(key, value, 0);
    }

    private static Object toStored(String key, @Nullable Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw notAllowed(key, "more than " + MAX_DEPTH + " lists or maps inside each other");
        }
        if (value instanceof Boolean) {
            return value;
        }
        if (value instanceof CharSequence) {
            return value.toString();
        }
        if (value instanceof Number number) {
            return toStoredNumber(key, number);
        }
        if (value instanceof Map<?, ?> map) {
            return toStoredMap(key, map, depth);
        }
        if (value instanceof Collection<?> collection) {
            List<Object> elements = new ArrayList<>();
            collection.forEach(element -> elements.add(toStored(key, element, depth + 1)));
            return Collections.unmodifiableList(elements);
        }
        throw notAllowed(key, describeType(value) + ". Store a text or an ID instead");
    }

    private static String describeType(@Nullable Object value) {
        return value == null ? "null" : "a " + value.getClass().getName();
    }

    private static Map<String, Object> toStoredMap(String key, Map<?, ?> map, int depth) {
        Map<String, Object> entries = new LinkedHashMap<>();
        map.forEach((name, entry) -> {
            if (!(name instanceof String text)) {
                throw notAllowed(key, "a map with keys that are not texts");
            }
            entries.put(text, toStored(key, entry, depth + 1));
        });
        return Collections.unmodifiableMap(entries);
    }

    private static Number toStoredNumber(String key, Number number) {
        BigDecimal exact;
        try {
            exact = new BigDecimal(number.toString());
        } catch (NumberFormatException exception) {
            throw notAllowed(key, "a number that is not finite", exception);
        }
        boolean isInteger = !(number instanceof Double || number instanceof Float || number instanceof BigDecimal);
        Number stored = isInteger ? (Number) exact.toBigInteger().longValue() : (Number) exact.doubleValue();
        if (new BigDecimal(stored.toString()).compareTo(exact) != 0) {
            throw notAllowed(key, "a number that needs more than 64 bits. Store it as a text instead");
        }
        return stored;
    }

    private static IllegalArgumentException notAllowed(String key, String what) {
        return notAllowed(key, what, null);
    }

    private static IllegalArgumentException notAllowed(String key, String what, @Nullable Throwable cause) {
        return new IllegalArgumentException(
                "The value for \"" + key + "\" cannot be stored in a flow. Texts, booleans, numbers, lists and maps are"
                        + " allowed, but it is or contains " + what,
                cause);
    }

    /**
     * Returns a stored value as the type that the application wants.
     *
     * @throws IllegalArgumentException when it has another type. The message never contains the value
     */
    static <T> T toType(String key, Object value, Class<T> type) {
        // The wrapper of a primitive type, and otherwise the type itself.
        Class<?> target = MethodType.methodType(type).wrap().returnType();
        Object converted = value instanceof Number number && Number.class.isAssignableFrom(target)
                ? toNumber(number, target)
                : value;
        if (!target.isInstance(converted)) {
            throw new IllegalArgumentException("The value for \"" + key + "\" is a "
                    + value.getClass().getSimpleName() + " and cannot be read as " + type.getSimpleName());
        }
        @SuppressWarnings("unchecked")
        T result = (T) converted;
        return result;
    }

    /** Returns null when the number does not fit exactly. */
    private static @Nullable Object toNumber(Number number, Class<?> type) {
        BigDecimal exact = new BigDecimal(number.toString());
        try {
            if (type == Integer.class) {
                return exact.intValueExact();
            }
            if (type == Long.class) {
                return exact.longValueExact();
            }
            if (type == BigInteger.class) {
                return exact.toBigIntegerExact();
            }
        } catch (ArithmeticException exception) {
            return null;
        }
        if (type == BigDecimal.class) {
            return exact;
        }
        return type == Double.class ? (Object) number.doubleValue() : number;
    }
}
