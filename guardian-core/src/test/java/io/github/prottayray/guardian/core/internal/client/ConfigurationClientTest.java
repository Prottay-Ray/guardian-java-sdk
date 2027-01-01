package io.github.prottayray.guardian.core.internal.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ConfigurationClientTest {

    private static final String OTHER_SECRET = "BBECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

    private FakeGuardianServer server;
    private ConfigurationClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = FakeGuardianServer.start();
        server.publish(SampleFlow.of(1, 10), SampleFlow.of(2, 20), SampleFlow.of(3, 30));
        client = Connections.clientOf(server);
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void whenSettingsAreLoaded_thenTheyNameTheVersions() throws ConfigurationLoadException, JsonException {
        DeliveredSettings settings = client.loadSettings(null).orElseThrow();

        assertThat(settings.flows()).hasSize(3);
        assertThat(settings.flows().get(0).required("versionIds", JsonType.listOf(JsonType.ID)))
                .containsExactly(SampleFlow.id(10));
        assertThat(settings.audienceId()).isEqualTo("team-a");
        assertThat(server.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.userAgent()).startsWith("guardian-java-sdk/"));
    }

    @Test
    void whenNothingChanged_thenAnswerIsEmpty() throws ConfigurationLoadException {
        String snapshotId = client.loadSettings(null).orElseThrow().snapshotId();

        assertThat(client.loadSettings(snapshotId)).isEmpty();
        assertThat(server.requests())
                .last()
                .satisfies(request -> assertThat(request.status()).isEqualTo(304));
    }

    // Otherwise an instance that has no flows, or misses some versions, would believe that it has everything.
    @Test
    void whenProxySaysThatNothingChangedWithoutBeingAsked_thenLoadFails() {
        server.answerNext(exchange -> exchange.sendResponseHeaders(304, -1));

        assertFails(Reason.INVALID_ANSWER, "answered that nothing changed, although this application did not ask for");
    }

    @Test
    void whenVersionIsNoLongerDelivered_thenItIsLeftOut() throws ConfigurationLoadException, JsonException {
        List<JsonObject> versions =
                client.loadVersions(List.of(SampleFlow.id(10), SampleFlow.id(11), SampleFlow.id(30)));

        assertThat(versions).hasSize(2);
        assertThat(versions.get(1).required("flowVersionId", JsonType.ID)).isEqualTo(SampleFlow.id(30));
        assertThat(server.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.uri())
                        .endsWith("?ids=%s,%s,%s".formatted(SampleFlow.id(10), SampleFlow.id(11), SampleFlow.id(30))));
    }

    @Test
    void whenStateIsSent_thenItsBodyIsPartOfTheSignature() throws ConfigurationLoadException {
        String state = "{\"versions\": [], \"text\": \"\u00fc\"}";

        assertThat(client.receive(state)).isTrue();

        assertThat(server.reports()).containsExactly(state);
    }

    @Test
    void whenStateIsNotAccepted_thenOnlyMistakesInItAreNoReasonToTryAgain() throws ConfigurationLoadException {
        server.answerNext(400, "application/problem+json", "{\"code\": \"INVALID_REQUEST\"}");
        assertThat(client.receive("{}")).isFalse();

        server.answerNext(503, "application/problem+json", "{\"code\": \"DEPENDENCY_UNAVAILABLE\"}");
        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> client.receive("{}"))
                .withMessageContaining("503 DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void whenSecretIsWrong_thenItIsRejectedWithoutShowingIt() {
        client = Connections.clientOf(server, OTHER_SECRET, Clock.systemUTC());

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> client.loadSettings(null))
                .satisfies(exception -> {
                    assertThat(exception.getReason()).isEqualTo(Reason.REJECTED);
                    assertThat(exception.getReason().isTemporary()).isFalse();
                    assertThat(exception)
                            .hasMessageContaining("401 SDK_AUTHENTICATION_FAILED. It does not say why")
                            .hasMessageContaining("revoked or replaced")
                            .hasMessageContaining("allowed networks");
                    assertThat(exception.toString()).doesNotContain(OTHER_SECRET);
                });
    }

    @Test
    void whenClocksDiffer_thenMessageSaysByHowMuch() {
        Clock slowClock =
                Clock.offset(Clock.systemUTC(), Duration.ofMinutes(-20).minusSeconds(5));
        client = Connections.clientOf(server, FakeGuardianServer.SECRET, slowClock);

        assertFails(Reason.REJECTED, "The clock of this computer is 20 minutes behind the clock of the server");
    }

    @Test
    void whenServerDoesNotAnswer_thenLoadTimesOut() {
        CountDownLatch never = new CountDownLatch(1);
        server.answerNext(exchange -> await(never));

        assertFails(Reason.TIMEOUT, "did not answer completely within 500 ms");
    }

    @Test
    void whenBodyStallsHalfway_thenLoadTimesOut() {
        CountDownLatch never = new CountDownLatch(1);
        server.answerNext(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"contractVersion\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            await(never);
        });

        assertFails(Reason.TIMEOUT, "did not answer completely within 500 ms");
    }

    @Test
    void whenConnectionEndsHalfway_thenNothingIsUsed() {
        server.answerNext(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"contractVersion\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            throw new IOException("The connection breaks");
        });

        assertFails(Reason.UNREACHABLE, "The connection to " + server.url() + " failed");
    }

    @Test
    void whenAnswerIsUnpacked_thenItCannotFillTheMemory() throws IOException {
        // Unpacking this much takes long on a busy computer.
        client = Connections.clientOf(server, FakeGuardianServer.SECRET, Clock.systemUTC(), Duration.ofSeconds(30));
        answerPacked(new byte[LimitedBody.MAX_SIZE + 1], 0);

        assertFails(Reason.INVALID_ANSWER, "the answer has more than 67108864 bytes");
    }

    @Test
    void whenPackedAnswerIsDamaged_thenNothingIsUsed() throws IOException {
        answerPacked("{}".getBytes(StandardCharsets.UTF_8), 5);

        assertFails(Reason.INVALID_ANSWER, "The answer cannot be unpacked");
    }

    @Test
    void whenProxyUnpacksAnswer_thenItIsReadToo() {
        server.answerNext(exchange -> {
            byte[] body = "{\"items\": []}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        });

        assertThatNoException().isThrownBy(() -> client.loadVersions(List.of(SampleFlow.id(10))));
    }

    private void answerPacked(byte[] body, int missingBytes) throws IOException {
        // Not while the client waits, because packing much takes long on a busy computer.
        byte[] packed = FakeGuardianServer.pack(body);
        server.answerNext(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, packed.length - missingBytes);
            exchange.getResponseBody().write(packed, 0, packed.length - missingBytes);
        });
    }

    @Test
    void whenServerIsDown_thenMessageNamesItsAddress() {
        server.close();

        assertFails(Reason.UNREACHABLE, "The connection to " + server.url() + " failed: ");
    }

    @Test
    void whenContractIsUnknown_thenItIsNotUsed() {
        server.setContractVersion("2");

        assertFails(Reason.UNSUPPORTED_CONTRACT, "this SDK knows only version 1");
    }

    @Test
    void whenAnotherSiteAnswers_thenAddressIsWrong() {
        server.answerNext(200, "text/html", "<html>");
        assertFails(Reason.WRONG_ADDRESS, "answered with text/html instead of a configuration");

        server.answerNext(404, "text/plain", "");
        assertFails(Reason.WRONG_ADDRESS, "answered with status 404");

        server.answerNext(exchange -> {
            exchange.getResponseHeaders().set("Location", "/somewhere-else");
            exchange.sendResponseHeaders(302, -1);
        });
        assertFails(Reason.WRONG_ADDRESS, "answered with status 302");
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void whenServerHasProblem_thenItCanBeTriedAgain() {
        server.answerNext(503, "application/problem+json", "{\"code\": \"DEPENDENCY_UNAVAILABLE\"}");

        assertFails(Reason.UNAVAILABLE, "503 DEPENDENCY_UNAVAILABLE");
        assertThat(Reason.UNAVAILABLE.isTemporary()).isTrue();
    }

    @Test
    void whenAnswerIsNotJson_thenItIsInvalid() {
        server.answerNext(200, "application/json", "{\"contractVersion\": \"1\"");
        assertFails(Reason.INVALID_ANSWER, "Invalid JSON at line 1");

        server.answerNext(200, "application/json", "{\"contractVersion\": \"1\"}");
        assertFails(Reason.INVALID_ANSWER, "snapshotId is missing");
    }

    private void assertFails(Reason reason, String message) {
        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> client.loadSettings(null))
                .withMessageContaining(message)
                .satisfies(exception -> assertThat(exception.getReason()).isEqualTo(reason));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
