package io.github.prottayray.guardian.core.internal.client;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The secret that signs requests to guardian-server. It can sign a text, but it never shows itself. */
public final class CredentialSecret {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int BYTES = 32;

    private final SecretKeySpec key;

    private CredentialSecret(byte[] value) {
        key = new SecretKeySpec(value, ALGORITHM);
    }

    /** Empty when the text is not a secret as the console shows it. */
    public static Optional<CredentialSecret> parse(String text) {
        try {
            byte[] value = Base64.getUrlDecoder().decode(text);
            return value.length == BYTES ? Optional.of(new CredentialSecret(value)) : Optional.empty();
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    String sign(String text) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Every Java runtime supports " + ALGORITHM, exception);
        }
    }

    @Override
    public String toString() {
        return "CredentialSecret[hidden]";
    }
}
