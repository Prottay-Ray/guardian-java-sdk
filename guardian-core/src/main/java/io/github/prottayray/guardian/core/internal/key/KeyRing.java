package io.github.prottayray.guardian.core.internal.key;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

public final class KeyRing {

    private final Map<String, MasterKey> keys;
    private final String activeId;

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

    public Map<String, byte[]> deriveAll(KeyPurpose purpose, KeyScope scope) {
        return keys.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().derive(purpose, scope)));
    }

    public Map<String, String> fingerprints() {
        Map<String, String> fingerprints = new TreeMap<>();
        keys.forEach((id, key) -> fingerprints.put(id, key.fingerprint()));
        return fingerprints;
    }
}
