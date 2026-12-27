package io.github.prottayray.guardian.core.internal.key;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class KeyRingTest {

    private static final byte[] TEXT = "Correct horse battery staple 42".getBytes(StandardCharsets.US_ASCII);

    @Test
    void whenPurposeOrScopeDiffers_thenKeysAreDifferent() {
        KeyRing ring = TestKeys.ring("k1", "k2");
        List<KeyScope> scopes = List.of(
                new KeyScope(1, null),
                new KeyScope(1, ""),
                new KeyScope(1, "a"),
                new KeyScope(11, null),
                new KeyScope(1, "1"));

        Set<String> keys = new HashSet<>();
        for (KeyPurpose purpose : KeyPurpose.values()) {
            for (KeyScope scope : scopes) {
                ring.deriveAll(purpose, scope)
                        .values()
                        .forEach(key -> keys.add(HexFormat.of().formatHex(key)));
            }
        }

        assertThat(keys).hasSize(2 * KeyPurpose.values().length * scopes.size());
    }

    @Test
    void whenTwoServicesHaveTheSameKey_thenFingerprintsAreEqual() {
        MasterKey key = TestKeys.random();

        assertThat(new KeyRing(Map.of("a", key), "a").fingerprints().get("a"))
                .hasSize(8)
                .isEqualTo(new KeyRing(Map.of("b", key), "b").fingerprints().get("b"))
                .isNotEqualTo(TestKeys.ring("a").fingerprints().get("a"));
    }

    @ParameterizedTest
    @CsvSource({
        "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=, is not random",
        "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8, is not random",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=, is not random",
        "c2hvcnQ=, has 5 bytes instead of 32",
        "my secret, is not Base64"
    })
    void whenKeyIsWeak_thenItIsRefusedWithoutShowingIt(String text, String problem) {
        assertThatExceptionOfType(InvalidKeyException.class)
                .isThrownBy(() -> MasterKey.parse(text))
                .withMessage(problem);
    }

    /** A space and a tilde are the first and the last printable character. */
    @ParameterizedTest
    @CsvSource({"20, false", "7e, false", "1f, true", "7f, true", "80, true", "ff, true"})
    void whenAllBytesArePrintable_thenKeyIsRefused(String lastByte, boolean isAccepted) {
        byte[] bytes = HexFormat.of().parseHex(HexFormat.of().formatHex(TEXT) + lastByte);
        String key = Base64.getEncoder().encodeToString(bytes);

        if (isAccepted) {
            assertThatCode(() -> MasterKey.parse(key)).doesNotThrowAnyException();
        } else {
            assertThatExceptionOfType(InvalidKeyException.class)
                    .isThrownBy(() -> MasterKey.parse(key))
                    .withMessage("is not random");
        }
    }

    @Test
    void whenKeyUsesTheUrlAlphabet_thenItIsTheSameKey() throws InvalidKeyException {
        byte[] bytes =
                HexFormat.of().parseHex("fbff3e8f5a1c77d2" + "0912ab34cd56ef7889fa0b1c2d3e4f50" + "6172839405a6b7c8");

        assertThat(MasterKey.parse(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
                .isEqualTo(MasterKey.parse(Base64.getEncoder().encodeToString(bytes)))
                .hasToString("MasterKey[hidden]");
    }
}
