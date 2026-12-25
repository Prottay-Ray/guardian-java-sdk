package io.github.prottayray.guardian.spring.boot;

import java.util.Locale;
import org.springframework.boot.actuate.endpoint.SanitizableData;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;

/** Hides the secret in the endpoints env and configprops, also when the application shows all values there. */
final class SecretSanitizer implements SanitizingFunction {

    private static final String SECRET = "guardiancredentialsecret";

    @Override
    public SanitizableData apply(SanitizableData data) {
        // The same property can be written as guardian.credential-secret or GUARDIAN_CREDENTIAL_SECRET.
        String name = data.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return SECRET.equals(name) ? data.withValue(SanitizableData.SANITIZED_VALUE) : data;
    }
}
