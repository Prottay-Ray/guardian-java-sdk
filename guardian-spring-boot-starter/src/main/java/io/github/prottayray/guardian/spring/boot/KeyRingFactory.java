package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.key.InvalidKeyException;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;

/** Reads the keys of the deployment, or reports what is wrong with them. No message contains a key. */
final class KeyRingFactory {

    private static final String KEYS = "guardian.keys";
    private static final String ACTIVE_KEY = "guardian.active-key-id";
    // The ID is part of every cookie.
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final GuardianProperties properties;
    private final PropertyChecker checker;
    private final Map<String, MasterKey> keys = new HashMap<>();

    private KeyRingFactory(GuardianProperties properties, PropertyChecker checker) {
        this.properties = properties;
        this.checker = checker;
    }

    /** Returns the keys. Empty when a problem was reported. */
    static Optional<KeyRing> create(GuardianProperties properties, PropertyChecker checker) {
        return new KeyRingFactory(properties, checker).create();
    }

    private Optional<KeyRing> create() {
        if (properties.keys().isEmpty()) {
            checker.report(
                    KEYS,
                    "is missing. Set the environment variable GUARDIAN_KEYS_K1, or the property guardian.keys.k1, to 32"
                            + " random bytes in Base64, for example from \"openssl rand"
                            + " -base64 32\". All services of a flow need the same key, and each environment its own");
            return Optional.empty();
        }
        properties.keys().forEach(this::read);
        String activeId = activeId();
        boolean isComplete =
                activeId != null && keys.size() == properties.keys().size();
        return isComplete ? Optional.of(new KeyRing(keys, activeId)) : Optional.empty();
    }

    private void read(String id, String text) {
        String name = KEYS + "." + id;
        if (!KEY_ID.matcher(id).matches()) {
            checker.report(name, "has an ID that is not allowed. It can have at most 32 letters, digits, _ and -");
            return;
        }
        try {
            MasterKey key = MasterKey.parse(text);
            if (isCredentialSecret(key)) {
                checker.report(name, "is the same as guardian.credential-secret. Create a key of its own");
            } else if (keys.containsValue(key)) {
                checker.report(name, "is the same as another key. Create a new one");
            } else {
                keys.put(id, key);
            }
        } catch (InvalidKeyException exception) {
            checker.report(
                    name,
                    exception.getMessage() + ". It has to be 32 random bytes in Base64, for example from \"openssl rand"
                            + " -base64 32\"");
        }
    }

    private boolean isCredentialSecret(MasterKey key) {
        String secret = properties.credentialSecret();
        try {
            return StringUtils.hasText(secret) && MasterKey.parse(secret).equals(key);
        } catch (InvalidKeyException exception) {
            return false;
        }
    }

    private @Nullable String activeId() {
        String id = properties.activeKeyId();
        if (StringUtils.hasText(id)) {
            if (!properties.keys().containsKey(id)) {
                checker.report(ACTIVE_KEY, "is \"" + id + "\", but there is no guardian.keys." + id);
                return null;
            }
            return id;
        }
        if (properties.keys().size() > 1) {
            checker.report(ACTIVE_KEY, "is missing. With more than one key, it says which one new cookies use");
            return null;
        }
        return properties.keys().keySet().iterator().next();
    }
}
