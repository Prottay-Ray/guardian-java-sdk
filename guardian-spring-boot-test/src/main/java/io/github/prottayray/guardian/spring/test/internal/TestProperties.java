package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.key.InvalidKeyException;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Replaces what a test does not have: the server, the credential, the keys and Redis. Everything is new for every
 * application context, so nothing from a test works anywhere else.
 *
 * @param values the properties by name
 */
record TestProperties(Map<String, Object> values, KeyRing keyRing) {

    private static final String KEYS = "guardian.keys";
    private static final String SERVICE_NAME = "guardian.service-name";
    private static final String DEFAULT_KEY = "test";
    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    static TestProperties create(ConfigurableEnvironment environment) {
        Map<String, Object> values = new HashMap<>();
        // Nobody uses this address. The name cannot exist.
        values.put("guardian.server-url", "https://guardian-server.invalid");
        values.put("guardian.credential-id", "test");
        values.put(
                "guardian.credential-secret", randomText(Base64.getUrlEncoder().withoutPadding()));
        values.put("guardian.audience-id", "");
        values.put("guardian.redis.url", "");
        values.put("guardian.redis.host", "");
        values.put("guardian.redis.sentinel.master", "");
        if (!hasText(environment, SERVICE_NAME) && !hasText(environment, "spring.application.name")) {
            values.put(SERVICE_NAME, "application");
        }
        KeyRing keyRing = addKeys(environment, values);
        return new TestProperties(values, keyRing);
    }

    private static boolean hasText(Environment environment, String name) {
        return StringUtils.hasText(environment.getProperty(name));
    }

    // A map of properties contains the entries of all sources, so every key of the application needs a new value.
    private static KeyRing addKeys(ConfigurableEnvironment environment, Map<String, Object> values) {
        Set<String> ids = new TreeSet<>(Set.of(DEFAULT_KEY));
        ConfigurationPropertyName parent = ConfigurationPropertyName.of(KEYS);
        ConfigurationPropertySources.from(environment.getPropertySources()).forEach(source -> {
            if (source instanceof IterableConfigurationPropertySource iterable) {
                iterable.stream()
                        .filter(parent::isParentOf)
                        .forEach(name -> ids.add(name.getLastElement(ConfigurationPropertyName.Form.ORIGINAL)));
            }
        });
        Map<String, MasterKey> keys = new HashMap<>();
        for (String id : ids) {
            String key = randomText(Base64.getEncoder());
            values.put(KEYS + "[" + id + "]", key);
            keys.put(id, parse(key));
        }
        values.put("guardian.active-key-id", DEFAULT_KEY);
        return new KeyRing(keys, DEFAULT_KEY);
    }

    private static MasterKey parse(String key) {
        try {
            return MasterKey.parse(key);
        } catch (InvalidKeyException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String randomText(Base64.Encoder encoder) {
        byte[] secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        return encoder.encodeToString(secret);
    }

    MapPropertySource toSource() {
        return new MapPropertySource("Guardian in tests", values);
    }

    /** Without the keys, like everywhere else. */
    @Override
    public String toString() {
        return "TestProperties" + values.keySet();
    }
}
