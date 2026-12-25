package io.github.prottayray.guardian.core.internal.key;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** Random keys, because the SDK refuses fixed ones that are easy to guess. */
public final class TestKeys {

    private static final SecureRandom RANDOM = new SecureRandom();

    private TestKeys() {}

    public static MasterKey random() {
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        try {
            return MasterKey.parse(Base64.getEncoder().encodeToString(key));
        } catch (InvalidKeyException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** A key ring with a random key for each ID. The first one is active. */
    public static KeyRing ring(String... ids) {
        Map<String, MasterKey> keys = new HashMap<>();
        for (String id : ids) {
            keys.put(id, random());
        }
        return new KeyRing(keys, ids[0]);
    }
}
