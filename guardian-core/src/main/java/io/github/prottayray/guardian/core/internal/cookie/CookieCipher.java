package io.github.prottayray.guardian.core.internal.cookie;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.DirectDecrypter;
import com.nimbusds.jose.crypto.DirectEncrypter;
import com.nimbusds.jose.util.Base64URL;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import java.text.ParseException;
import java.util.HashMap;
import java.util.Map;

/**
 * Encrypts and authenticates the content of cookies as JWE with {@code dir} and {@code A256CBC-HS512}. Decision 26
 * explains the choice.
 *
 * <p>Nothing in a cookie decides how it is read. Its header has to be exactly one that this class writes.
 */
final class CookieCipher {

    private static final int BLOCK_BYTES = 16;
    private static final int TAG_BYTES = 32;
    private static final int SEPARATORS = 4;
    private static final int PARTS = 5;

    private final JWEHeader activeHeader;
    private final byte[] activeKey;
    private final Map<String, byte[]> keysByHeader = new HashMap<>();

    CookieCipher(KeyRing keyRing, KeyScope scope) {
        Map<String, byte[]> keys = keyRing.deriveAll(KeyPurpose.COOKIE, scope);
        keys.forEach((id, key) -> keysByHeader.put(headerFor(id).toBase64URL().toString(), key));
        activeHeader = headerFor(keyRing.activeId());
        activeKey = keys.get(keyRing.activeId());
    }

    private static JWEHeader headerFor(String keyId) {
        return new JWEHeader.Builder(JWEAlgorithm.DIR, EncryptionMethod.A256CBC_HS512)
                .keyID(keyId)
                .build();
    }

    String encrypt(byte[] content) {
        try {
            JWEObject cookie = new JWEObject(activeHeader, new Payload(content));
            cookie.encrypt(new DirectEncrypter(activeKey));
            return cookie.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException("This Java runtime cannot encrypt a cookie", exception);
        }
    }

    /** The length of an encrypted cookie. */
    int lengthFor(int contentBytes) {
        // CBC always adds at least one byte to fill the last block.
        int encryptedBytes = (contentBytes / BLOCK_BYTES + 1) * BLOCK_BYTES;
        return activeHeader.toBase64URL().toString().length()
                + encodedLength(BLOCK_BYTES)
                + encodedLength(encryptedBytes)
                + encodedLength(TAG_BYTES)
                + SEPARATORS;
    }

    private static int encodedLength(int bytes) {
        final int bitsPerByte = 8;
        final int bitsPerCharacter = 6;
        return (bytes * bitsPerByte + bitsPerCharacter - 1) / bitsPerCharacter;
    }

    /** Returns the content, or fails without saying more than the log may contain. */
    // The messages of the library could contain parts of the cookie, so its exceptions are not kept as the cause.
    @SuppressWarnings("PMD.PreserveStackTrace")
    byte[] decrypt(String value) throws UnreadableCookieException {
        String[] parts = value.split("\\.", -1);
        if (parts.length != PARTS) {
            throw new UnreadableCookieException("is not a cookie of Guardian");
        }
        byte[] key = keysByHeader.get(parts[0]);
        if (key == null) {
            throw new UnreadableCookieException("uses an unknown key or algorithm");
        }
        for (String part : parts) {
            requireOnlySpelling(part);
        }
        try {
            JWEObject cookie = JWEObject.parse(value);
            cookie.decrypt(new DirectDecrypter(key));
            return cookie.getPayload().toBytes();
        } catch (ParseException | JOSEException | IllegalArgumentException exception) {
            throw new UnreadableCookieException(
                    "was changed, or comes from another environment, audience or service with another key");
        }
    }

    // Base64URL has unused bits at the end, so several texts can mean the same bytes. Only one of them is ours.
    private static void requireOnlySpelling(String part) throws UnreadableCookieException {
        if (!Base64URL.encode(new Base64URL(part).decode()).toString().equals(part)) {
            throw new UnreadableCookieException("was changed");
        }
    }
}
