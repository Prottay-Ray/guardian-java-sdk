package io.github.prottayray.guardian.core.internal.client;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CredentialSecretTest {

    @Test
    void whenSecretIsPrinted_thenItStaysHidden() {
        CredentialSecret secret =
                CredentialSecret.parse(FakeGuardianServer.SECRET).orElseThrow();

        assertThat(secret).hasToString("CredentialSecret[hidden]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "too-short", "not base64 at all!", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8AAAA"})
    void whenTextIsNoSecret_thenItIsRejected(String text) {
        assertThat(CredentialSecret.parse(text)).isEmpty();
    }
}
