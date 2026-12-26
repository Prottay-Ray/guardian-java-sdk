package io.github.prottayray.guardian.core.internal.cookie;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.CompressionAlgorithm;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.DirectDecrypter;
import com.nimbusds.jose.crypto.DirectEncrypter;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RunCookiesTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final CookieSettings SETTINGS = new CookieSettings(null, true, 4_096, 7_168);
    private static final KeyScope SCOPE = new KeyScope(1, null);
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.";

    private final MasterKey key = TestKeys.random();
    private final KeyRing ring = new KeyRing(Map.of("k1", key), "k1");
    private final RunCookies cookies = new RunCookies(SETTINGS, ring, SCOPE);

    @Test
    void whenRunIsWritten_thenItIsReadCompletely() {
        Run run = run(Map.of("id", 5L, "price", 9.5, "tags", List.of("ä", true), "user", Map.of("name", "x")));

        CookieChange cookie = cookies.set(7, run, NOW);

        assertThat(cookie.name()).isEqualTo("__Host-guardian-7");
        assertThat(cookie.maxAge()).isEqualTo(Duration.ofSeconds(61));
        assertThat(read(cookies, 7, cookie.value()).run()).isEqualTo(run);
        assertThat(cookies.sizeOf(7, run))
                .isEqualTo(cookie.name().length() + cookie.value().length());
        assertThat(cookie.toString() + run).doesNotContain(cookie.value()).doesNotContain("price");
    }

    @Test
    void whenAnyCharacterIsChanged_thenCookieIsWorthless() {
        String value = cookies.set(7, run(Map.of("id", 5L)), NOW).value();

        for (int position = 0; position < value.length(); position++) {
            for (char character : ALPHABET.toCharArray()) {
                String changed = value.substring(0, position) + character + value.substring(position + 1);
                if (!changed.equals(value)) {
                    assertThat(read(cookies, 7, changed).run())
                            .as(position + " " + character)
                            .isNull();
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "x", "....", "a.b.c.d.e", "eyJhbGciOiJub25lIn0..."})
    void whenCookieIsNoCookieOfGuardian_thenThereIsNoRun(String value) {
        assertThat(read(cookies, 7, value).run()).isNull();
    }

    @Test
    void whenCookieComesFromElsewhere_thenThereIsNoRun() {
        String value = cookies.set(7, run(Map.of()), NOW).value();

        for (RunCookies other : List.of(
                new RunCookies(SETTINGS, ring, new KeyScope(2, null)),
                new RunCookies(SETTINGS, ring, new KeyScope(1, "team-a")),
                new RunCookies(SETTINGS, TestKeys.ring("k1"), SCOPE))) {
            assertThat(read(other, 7, value).problem()).startsWith("its cookie was changed, or comes from another");
        }
        assertThat(read(new RunCookies(SETTINGS, TestKeys.ring("k2"), SCOPE), 7, value)
                        .problem())
                .isEqualTo("its cookie uses an unknown key or algorithm");
        assertThat(read(cookies, 8, value).problem())
                .isEqualTo("its cookie belongs to another flow, environment or audience");
    }

    @Test
    void whenKeyIsRotated_thenOldCookiesStillWorkAndNewOnesUseTheNewKey() {
        String old = cookies.set(7, run(Map.of()), NOW).value();
        KeyRing both = new KeyRing(Map.of("k1", key, "k2", TestKeys.random()), "k2");
        RunCookies rotated = new RunCookies(SETTINGS, both, SCOPE);

        assertThat(read(rotated, 7, old).run()).isNotNull();
        String renewed = rotated.set(7, run(Map.of()), NOW).value();
        assertThat(read(rotated, 7, renewed).run()).isNotNull();
        assertThat(read(cookies, 7, renewed).run()).isNull();
    }

    @Test
    void whenRightKeyIsUsedWithAnotherHeader_thenCookieIsRefused() throws JOSEException, ParseException {
        byte[] derived = ring.deriveAll(KeyPurpose.COOKIE, SCOPE).get("k1");
        JWEObject valid = JWEObject.parse(cookies.set(7, run(Map.of()), NOW).value());
        valid.decrypt(new DirectDecrypter(derived));
        byte[] content = valid.getPayload().toBytes();
        JWEHeader.Builder own = new JWEHeader.Builder(JWEAlgorithm.DIR, EncryptionMethod.A256CBC_HS512).keyID("k1");
        assertThat(read(cookies, 7, encrypt(own.build(), derived, content)).run())
                .isNotNull();

        for (String refused : List.of(
                encrypt(own.compressionAlgorithm(CompressionAlgorithm.DEF).build(), derived, content),
                encrypt(own.compressionAlgorithm(null).contentType("json").build(), derived, content),
                encrypt(
                        new JWEHeader.Builder(JWEAlgorithm.DIR, EncryptionMethod.A256GCM)
                                .keyID("k1")
                                .build(),
                        Arrays.copyOf(derived, 32),
                        content))) {
            assertThat(read(cookies, 7, refused).problem()).isEqualTo("its cookie uses an unknown key or algorithm");
        }
    }

    @Test
    void whenRunHasExpired_thenItIsNotFound() {
        String value = cookies.set(7, run(Map.of()), NOW).value();
        RequestCookies request = new RequestCookies(Map.of("__Host-guardian-7", value), 0);

        assertThat(cookies.find(request, Map.of(), 7, NOW.plusSeconds(65)).run())
                .isNotNull();
        assertThat(cookies.find(request, Map.of(), 7, NOW.plusSeconds(66)).problem())
                .isEqualTo("its run has expired");
    }

    @Test
    void whenContextGrows_thenSizeIsStillExact() {
        for (int length = 0; length < 50; length++) {
            Run run = run(Map.of("text", "x".repeat(length)));
            CookieChange cookie = cookies.set(7, run, NOW);
            assertThat(cookies.sizeOf(7, run))
                    .isEqualTo(cookie.name().length() + cookie.value().length());
        }
    }

    private static FoundRun read(RunCookies cookies, long flowId, String value) {
        return cookies.find(new RequestCookies(Map.of("__Host-guardian-" + flowId, value), 0), Map.of(), flowId, NOW);
    }

    private static String encrypt(JWEHeader header, byte[] key, byte[] content) throws JOSEException {
        JWEObject cookie = new JWEObject(header, new Payload(content));
        cookie.encrypt(new DirectEncrypter(key));
        return cookie.serialize();
    }

    private static Run run(Map<String, Object> context) {
        return new Run(
                "id",
                SampleFlow.id(1),
                "2",
                3,
                0,
                true,
                NOW.minusSeconds(5),
                NOW,
                NOW.plusSeconds(60),
                NOW.plusSeconds(90),
                null,
                context);
    }
}
