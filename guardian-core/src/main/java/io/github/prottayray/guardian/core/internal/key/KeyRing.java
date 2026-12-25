package io.github.prottayray.guardian.core.internal.key;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** All keys that this application accepts, and the one that it uses for new values. */
public final class KeyRing {

    private final Map<String, MasterKey> keys;
    private final String activeId;

    /**
     * Creates a key ring.
     *
     * @param activeId ID of one of the keys
     */
    public KeyRing(Map<String, MasterKey> keys, String activeId) {
        if (!keys.containsKey(activeId)) {
            throw new IllegalArgumentException("There is no key " + activeId);
        }
        this.keys = Map.copyOf(keys);
        this.activeId = activeId;
    }

    public String activeId() {
        return activeId;
    }

    /** Derives a key from each configured one, by key ID. */
    public Map<String, byte[]> deriveAll(KeyPurpose purpose, KeyScope scope) {
        return keys.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().derive(purpose, scope)));
    }

    /** What to compare between two services that should have the same keys. */
    public Map<String, String> fingerprints() {
        Map<String, String> fingerprints = new TreeMap<>();
        keys.forEach((id, key) -> fingerprints.put(id, key.fingerprint()));
        return fingerprints;
    }
}
