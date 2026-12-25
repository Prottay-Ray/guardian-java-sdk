package io.github.prottayray.guardian.core.internal.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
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
    void whenServerHasSeveralPages_thenAllAreLoaded() throws ConfigurationLoadException {
        server.setPageSize(2);

        ConfigurationDocument document = client.load(null).orElseThrow();

        assertThat(document.flowVersions()).hasSize(3);
        assertThat(document.audienceId()).isEqualTo("team-a");
        assertThat(server.requests())
                .hasSize(2)
                .allSatisfy(request -> assertThat(request.userAgent()).startsWith("guardian-java-sdk/"));
    }

    @Test
    void whenNothingChanged_thenOneRequestIsEnough() throws ConfigurationLoadException {
        server.setPageSize(2);
        String snapshotId = client.load(null).orElseThrow().snapshotId();

        assertThat(client.load(snapshotId)).isEmpty();
        assertThat(server.requests())
                .hasSize(3)
                .last()
                .satisfies(request -> assertThat(request.status()).isEqualTo(304));
    }

    @Test
    void whenConfigurationChangesBetweenPages_thenLoadStartsAgain() throws ConfigurationLoadException {
        server.setPageSize(2);
        String oldSnapshotId = client.load(null).orElseThrow().snapshotId();
        server.publish(SampleFlow.of(4, 40), SampleFlow.of(5, 50), SampleFlow.of(6, 60));
        server.answerNext(200, "application/json", firstPage(oldSnapshotId, oldSnapshotId + ":2"));

        ConfigurationDocument document = client.load(null).orElseThrow();

        assertThat(document.snapshotId()).isNotEqualTo(oldSnapshotId);
        assertThat(document.flowVersions()).hasSize(3);
    }

    @Test
    void whenConfigurationKeepsChanging_thenLoadGivesUp() {
        for (int i = 0; i < 4; i++) {
            server.answerNext(200, "application/json", firstPage("old", "old:2"));
            server.answerNext(409, "application/problem+json", "{\"code\": \"SNAPSHOT_CHANGED\"}");
        }

        assertFails(Reason.SNAPSHOT_CHANGED, "409 SNAPSHOT_CHANGED");
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void whenSecretIsWrong_thenItIsRejectedWithoutShowingIt() {
        client = Connections.clientOf(server, OTHER_SECRET, Clock.systemUTC());

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> client.load(null))
                .satisfies(exception -> {
                    assertThat(exception.getReason()).isEqualTo(Reason.REJECTED);
                    assertThat(exception.getReason().isTemporary()).isFalse();
                    assertThat(exception).hasMessageEndingWith("401 SDK_AUTHENTICATION_FAILED");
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
                .isThrownBy(() -> client.load(null))
                .withMessageContaining(message)
                .satisfies(exception -> assertThat(exception.getReason()).isEqualTo(reason));
    }

    private static String firstPage(String snapshotId, String nextCursor) {
        return """
                {"contractVersion": "1", "snapshotId": "%s", "deliveredAt": "2026-12-25T12:00:00Z", "environment": {},
                 "items": [], "nextCursor": "%s"}
                """.formatted(snapshotId, nextCursor);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
