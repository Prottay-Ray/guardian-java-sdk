package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Names the entries of the index in Redis. A name is an HMAC of the values, so that whoever can read Redis learns no
 * value and cannot try out which ones are there.
 */
final class IndexKeys {

    private static final String ALGORITHM = "HmacSHA256";

    private final Map<String, byte[]> keys;
    private final byte[] activeKey;
    private final String prefix;

    IndexKeys(KeyRing keyRing, KeyScope scope, String prefix) {
        this.keys = keyRing.deriveAll(KeyPurpose.INDEX, scope);
        this.activeKey = Objects.requireNonNull(keys.get(keyRing.activeId()));
        this.prefix = prefix;
    }

    /** The name for writing. */
    String active(UUID flowVersionId, ValueGroup group) {
        return name(activeKey, write(flowVersionId, group));
    }

    /** The names with every key that is accepted, because another instance can have used another one. */
    List<String> all(UUID flowVersionId, ValueGroup group) {
        byte[] content = write(flowVersionId, group);
        return keys.values().stream().map(key -> name(key, content)).toList();
    }

    private String name(byte[] key, byte[] content) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return prefix + ":index:" + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("This Java runtime has no " + ALGORITHM, exception);
        }
    }

    /** Every part has its type and length, so that two different groups never give the same bytes. */
    private static byte[] write(UUID flowVersionId, ValueGroup group) {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(content)) {
            writeText(output, flowVersionId.toString());
            writeText(output, group.name());
            for (Object value : group.values()) {
                writeText(output, typeOf(value));
                writeText(output, value.toString());
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Writing to memory failed", exception);
        }
        return content.toByteArray();
    }

    // These names must never change, because they are part of the hash.
    private static String typeOf(Object value) {
        if (value instanceof String) {
            return "text";
        }
        return value instanceof Boolean ? "flag" : "number";
    }

    private static void writeText(DataOutputStream output, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
}
