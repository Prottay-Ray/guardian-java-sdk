package io.github.prottayray.guardian.core.internal.run;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import org.jspecify.annotations.Nullable;

/**
 * The user to whom a run belongs. Only the encrypted run contains it.
 *
 * @param fingerprint short text that says nothing about the name, but is different for every name
 */
public record Owner(String fingerprint) {

    // Nobody finds another name with the same 128 bits, and a run that the client keeps has little room.
    private static final int BYTES = 16;

    static Owner named(String name) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8));
            return new Owner(Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, BYTES)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Every Java has SHA-256", exception);
        }
    }

    /** Takes the same time wherever the difference is. */
    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Owner owner
                && MessageDigest.isEqual(
                        fingerprint.getBytes(StandardCharsets.UTF_8),
                        owner.fingerprint.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public int hashCode() {
        return fingerprint.hashCode();
    }

    /** Without the fingerprint, because somebody could try out names. */
    @Override
    public String toString() {
        return "Owner";
    }
}
