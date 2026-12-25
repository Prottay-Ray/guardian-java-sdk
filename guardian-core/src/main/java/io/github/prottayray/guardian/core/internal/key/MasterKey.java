package io.github.prottayray.guardian.core.internal.key;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.stream.IntStream;

/** A key of the deployment. It is never used directly, only to derive others, and it never shows itself. */
public final class MasterKey {

    private static final int BYTES = 32;
    // A random key has fewer different bytes with a probability below 2^-50.
    private static final int LEAST_DIFFERENT_BYTES = 16;
    private static final byte[] SALT = "guardian-java-sdk/1".getBytes(StandardCharsets.UTF_8);

    private final byte[] value;

    private MasterKey(byte[] value) {
        this.value = value;
    }

    /**
     * Reads a key in Base64, in the standard or the URL alphabet.
     *
     * @throws InvalidKeyException with the reason, but never with the key
     */
    public static MasterKey parse(String text) throws InvalidKeyException {
        byte[] value = decode(text.trim());
        if (value.length != BYTES) {
            throw new InvalidKeyException("has " + value.length + " bytes instead of " + BYTES);
        }
        if (IntStream.range(0, BYTES).map(index -> value[index]).distinct().count() < LEAST_DIFFERENT_BYTES
                || isSequence(value)) {
            throw new InvalidKeyException("is not random");
        }
        return new MasterKey(value);
    }

    private static byte[] decode(String text) throws InvalidKeyException {
        try {
            return Base64.getDecoder().decode(text.replace('-', '+').replace('_', '/'));
        } catch (IllegalArgumentException exception) {
            throw new InvalidKeyException("is not Base64", exception);
        }
    }

    // Examples and tests often count from one byte to the next.
    private static boolean isSequence(byte[] value) {
        return IntStream.range(1, BYTES)
                .allMatch(index -> (byte) (value[index] - value[index - 1]) == value[1] - value[0]);
    }

    byte[] derive(KeyPurpose purpose, KeyScope scope) {
        return Hkdf.derive(value, SALT, scope.toInfo(purpose), purpose.bytes());
    }

    /** A text that is the same for the same key, and reveals nothing else about it. */
    String fingerprint() {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(derive(KeyPurpose.FINGERPRINT, new KeyScope(0, null)));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MasterKey key && MessageDigest.isEqual(value, key.value);
    }

    @Override
    public int hashCode() {
        return fingerprint().hashCode();
    }

    @Override
    public String toString() {
        return "MasterKey[hidden]";
    }
}
