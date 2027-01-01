package io.github.prottayray.guardian.core.internal.expression;

import java.util.AbstractMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

// Reads each value when an expression needs it, and only once. Only one thread at a time may use it.
public final class LazyValues extends AbstractMap<String, Object> implements BodyUse.Source {

    private final Map<String, Supplier<?>> sources;
    private final Map<String, Object> values = new HashMap<>();
    private final Map<String, UnreadableValueException> problems = new HashMap<>();

    // A source throws an UnreadableValueException when it cannot give its value.
    public LazyValues(Map<String, Supplier<?>> sources) {
        super();
        this.sources = Map.copyOf(sources);
    }

    @Override
    public @Nullable Object get(Object key) {
        Object value = values.get(key);
        if (value != null) {
            return value;
        }
        UnreadableValueException problem = problems.get(key);
        if (problem != null) {
            throw problem;
        }
        Supplier<?> source = sources.get(key);
        if (source != null) {
            try {
                value = source.get();
            } catch (UnreadableValueException exception) {
                // Many matchers can ask, and reading a large body again and again would take long.
                problems.put((String) key, exception);
                throw exception;
            }
            values.put((String) key, value);
        }
        return value;
    }

    @Override
    public void readForLater(String name) {
        Supplier<?> source = sources.get(name);
        if (source != null && !values.containsKey(name)) {
            try {
                values.put(name, source.get());
            } catch (UnreadableValueException exception) {
                problems.put(name, exception);
            }
        }
    }

    @Override
    public boolean containsKey(Object key) {
        return sources.containsKey(key);
    }

    @Override
    public Set<Entry<String, Object>> entrySet() {
        Map<String, Object> all = new LinkedHashMap<>();
        sources.keySet().forEach(name -> all.put(name, get(name)));
        return all.entrySet();
    }
}
