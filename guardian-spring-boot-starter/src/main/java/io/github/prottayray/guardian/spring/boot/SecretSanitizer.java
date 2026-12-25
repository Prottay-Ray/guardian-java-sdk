package io.github.prottayray.guardian.spring.boot;

import java.util.Locale;
import java.util.Set;
import org.springframework.boot.actuate.endpoint.SanitizableData;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;

/** Hides the secret, the keys and the passwords in the endpoints env and configprops, also when the application shows all values there. */
final class SecretSanitizer implements SanitizingFunction {

    // The address of Redis can contain its password.
    private static final Set<String> SECRETS = Set.of(
            "guardiancredentialsecret", "guardianredisurl", "guardianredispassword", "guardianredissentinelpassword");
    private static final String KEYS = "guardiankeys";

    @Override
    public SanitizableData apply(SanitizableData data) {
        // The same property can be written as guardian.credential-secret or GUARDIAN_CREDENTIAL_SECRET.
        String name = data.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return SECRETS.contains(name) || name.startsWith(KEYS) ? data.withValue(SanitizableData.SANITIZED_VALUE) : data;
    }
}
