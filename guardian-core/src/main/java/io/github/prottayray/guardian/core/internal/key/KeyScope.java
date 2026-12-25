package io.github.prottayray.guardian.core.internal.key;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/**
 * Where a derived key is valid. Keys of two scopes have nothing in common.
 *
 * @param audienceId null for none, which is different from every audience
 */
public record KeyScope(long environmentId, @Nullable String audienceId) {

    /** Every part has its length before it, so that two scopes never give the same bytes. */
    byte[] toInfo(KeyPurpose purpose) {
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(info)) {
            writeText(output, purpose.label());
            writeText(output, Long.toString(environmentId));
            output.writeBoolean(audienceId != null);
            writeText(output, audienceId == null ? "" : audienceId);
        } catch (IOException exception) {
            throw new UncheckedIOException("Writing to memory failed", exception);
        }
        return info.toByteArray();
    }

    private static void writeText(DataOutputStream output, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
}
