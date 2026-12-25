package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.values.CelByteString;
import dev.cel.common.values.NullValue;
import java.math.BigInteger;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Shows JSON values to CEL. CEL fails for a Java null, and it calls an integer beyond 64 bits just different from
 * every other number. Here the first is the null of CEL, and reading the second is an error.
 */
final class ValueView {

    // Comparing two short values takes about as long as searching in this many characters.
    private static final long WEIGHT_OF_VALUE = 8;

    private ValueView() {}

    static Object of(@Nullable Object value) {
        if (value == null) {
            return NullValue.NULL_VALUE;
        }
        if (value instanceof BigInteger) {
            throw new UnreadableValueException(UnreadableValueException.Problem.INVALID);
        }
        if (value instanceof Map<?, ?> map) {
            return new MapView(map);
        }
        return value instanceof List<?> list ? new ListView(list) : value;
    }

    /** How much work it is to read a value: one for each character, and more for everything else. */
    static long weightOf(@Nullable Object value) {
        if (value instanceof CharSequence text) {
            return WEIGHT_OF_VALUE + text.length();
        }
        if (value instanceof CelByteString bytes) {
            return WEIGHT_OF_VALUE + bytes.size();
        }
        // The original values, because a number that cannot be read is only an error for whoever uses it.
        if (value instanceof View view) {
            return weightOf(view.original());
        }
        if (value instanceof Map<?, ?> map) {
            return WEIGHT_OF_VALUE + weightOfAll(map.keySet()) + weightOfAll(map.values());
        }
        return value instanceof Collection<?> collection ? WEIGHT_OF_VALUE + weightOfAll(collection) : WEIGHT_OF_VALUE;
    }

    private static long weightOfAll(Collection<?> values) {
        long weight = 0;
        for (Object value : values) {
            weight += weightOf(value);
        }
        return weight;
    }

    /** What CEL sees instead of the original. */
    @FunctionalInterface
    private interface View {

        Object original();
    }

    private static final class MapView extends AbstractMap<Object, Object> implements View {

        private final Map<?, ?> values;

        MapView(Map<?, ?> values) {
            super();
            this.values = values;
        }

        @Override
        public @Nullable Object get(Object key) {
            Object value = values.get(key);
            return value == null && !values.containsKey(key) ? null : of(value);
        }

        @Override
        public boolean containsKey(Object key) {
            return values.containsKey(key);
        }

        @Override
        public int size() {
            return values.size();
        }

        @Override
        public Object original() {
            return values;
        }

        // Not copied into a set of its own, because that would calculate the hash of every value.
        @Override
        public Set<Entry<Object, Object>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<Object, Object>> iterator() {
                    return values.entrySet().stream()
                            .map(entry -> Map.<Object, Object>entry(entry.getKey(), of(entry.getValue())))
                            .iterator();
                }

                @Override
                public int size() {
                    return values.size();
                }
            };
        }
    }

    private static final class ListView extends AbstractList<Object> implements View {

        private final List<?> values;

        ListView(List<?> values) {
            super();
            this.values = values;
        }

        @Override
        public Object original() {
            return values;
        }

        @Override
        public Object get(int index) {
            return of(values.get(index));
        }

        @Override
        public int size() {
            return values.size();
        }
    }
}
