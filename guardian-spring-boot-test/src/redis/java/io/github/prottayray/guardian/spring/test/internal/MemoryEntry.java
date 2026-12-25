package io.github.prottayray.guardian.spring.test.internal;

import java.util.Map;
import java.util.TreeMap;

/** A value in {@link MemoryRedis} with its expiry. A simple text has the field "". */
public final class MemoryEntry {

    /** For an entry that does not expire. */
    static final long NEVER = Long.MAX_VALUE;

    private final Map<String, String> fields;
    private long expiresAt;

    MemoryEntry(Map<String, String> fields, long expiresAt) {
        this.fields = new TreeMap<>(fields);
        this.expiresAt = expiresAt;
    }

    public Map<String, String> fields() {
        return fields;
    }

    /** In milliseconds since 1970. */
    public long expiresAt() {
        return expiresAt;
    }

    void expireAt(long newExpiresAt) {
        expiresAt = newExpiresAt;
    }
}
