package io.github.prottayray.guardian.core.internal.key;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** The inputs are test case 1 and 3 of RFC 5869. The RFC has no results for SHA-512, so they come from Python. */
class HkdfTest {

    private static final byte[] KEY = HexFormat.of().parseHex("0b".repeat(22));

    @Test
    void whenAllInputsAreGiven_thenResultIsKnown() {
        byte[] salt = HexFormat.of().parseHex("000102030405060708090a0b0c");
        byte[] info = HexFormat.of().parseHex("f0f1f2f3f4f5f6f7f8f9");

        // 100 bytes need two rounds.
        assertThat(HexFormat.of().formatHex(Hkdf.derive(KEY, salt, info, 100)))
                .isEqualTo("832390086cda71fb47625bb5ceb168e4c8e26a1a16ed34d9fc7fe92c1481579338da362cb8d9f925d7cb"
                        + "cce0dff7098769cf15959867d571c1715450cb530137be3fb62f3cf32b84feba8f1eb1b563e20d9749b8"
                        + "640b8264c4b69b14ad5199115e1d609c");
    }

    @Test
    void whenSaltAndInfoAreEmpty_thenResultIsKnown() {
        assertThat(HexFormat.of().formatHex(Hkdf.derive(KEY, new byte[0], new byte[0], 42)))
                .isEqualTo("f5fa02b18298a72a8c23898a8703472c6eb179dc204c03425c970e3b164bf90fff22d04836d0e2343bac");
    }
}
