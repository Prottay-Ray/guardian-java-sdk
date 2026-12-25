package io.github.prottayray.guardian.spring.boot;

import java.util.Locale;
import org.springframework.boot.actuate.endpoint.SanitizableData;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;

/** Hides the secret and the keys in the endpoints env and configprops, also when the application shows all values there. */
final class SecretSanitizer implements SanitizingFunction {

    private static final String SECRET = "guardiancredentialsecret";
    private static final String KEYS = "guardiankeys";

    @Override
    public SanitizableData apply(SanitizableData data) {
        // The same property can be written as guardian.credential-secret or GUARDIAN_CREDENTIAL_SECRET.
        String name = data.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return SECRET.equals(name) || name.startsWith(KEYS) ? data.withValue(SanitizableData.SANITIZED_VALUE) : data;
    }
}
