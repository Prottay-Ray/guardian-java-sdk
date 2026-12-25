package io.github.prottayray.guardian.core.internal.expression;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Values that together say which run is meant, such as a payment ID. Two groups are the same when their names, the
 * types of their values and the values are the same. So the number 5 is not the text "5".
 *
 * @param values texts, whole numbers and flags
 */
public record ValueGroup(String name, List<Object> values) {

    // Each group is a question to Redis, and a caller could send many of them.
    private static final int MAX_GROUPS = 10;

    /** Reads what an expression returned. */
    static Set<ValueGroup> read(Object result) throws ExpressionException {
        if (!(result instanceof Map<?, ?> groups) || groups.size() > MAX_GROUPS) {
            throw new ExpressionException("The expression has to return at most " + MAX_GROUPS + " groups of values");
        }
        Set<ValueGroup> read = new LinkedHashSet<>();
        for (Map.Entry<?, ?> group : groups.entrySet()) {
            if (!(group.getKey() instanceof String name)
                    || !(group.getValue() instanceof List<?> values)
                    || values.isEmpty()) {
                throw new ExpressionException("Each group needs a name and a list with at least one value");
            }
            read.add(new ValueGroup(name, readValues(name, values)));
        }
        return read;
    }

    private static List<Object> readValues(String name, List<?> values) throws ExpressionException {
        List<Object> read = new ArrayList<>();
        for (Object value : values) {
            if (!isAllowed(value)) {
                throw new ExpressionException("The group \"" + name + "\" can only have texts that are not empty, whole"
                        + " numbers, true and false");
            }
            read.add(value);
        }
        return List.copyOf(read);
    }

    // Many runs would have an empty text, and none of them is the one that somebody means.
    private static boolean isAllowed(@Nullable Object value) {
        return value instanceof String text ? !text.isEmpty() : value instanceof Long || value instanceof Boolean;
    }

    /** Without the values, which can be private. */
    @Override
    public String toString() {
        return "ValueGroup[" + name + "]";
    }
}
