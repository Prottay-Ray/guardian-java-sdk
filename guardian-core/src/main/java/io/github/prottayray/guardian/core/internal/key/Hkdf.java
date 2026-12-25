package io.github.prottayray.guardian.core.internal.key;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HKDF-SHA-512 of RFC 5869. The JDK has it only since Java 25. */
final class Hkdf {

    private static final String ALGORITHM = "HmacSHA512";
    private static final int HASH_BYTES = 64;

    private Hkdf() {}

    static byte[] derive(byte[] key, byte[] salt, byte[] info, int length) {
        byte[] extracted = hmac(salt.length == 0 ? new byte[HASH_BYTES] : salt, key);
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] block = {};
        int number = 1;
        while (result.size() < length) {
            block = hmac(extracted, block, info, BigInteger.valueOf(number).toByteArray());
            result.writeBytes(block);
            number++;
        }
        Arrays.fill(extracted, (byte) 0);
        return Arrays.copyOf(result.toByteArray(), length);
    }

    private static byte[] hmac(byte[] key, byte[]... parts) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            for (byte[] part : parts) {
                mac.update(part);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Every Java runtime supports " + ALGORITHM, exception);
        }
    }
}
