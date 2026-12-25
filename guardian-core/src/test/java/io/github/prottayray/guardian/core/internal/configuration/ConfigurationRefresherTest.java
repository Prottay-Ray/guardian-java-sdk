package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.Connections;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class ConfigurationRefresherTest {

    private static final Duration INTERVAL = Duration.ofMillis(50);

    private final Logger logger =
            (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian.core.internal.configuration");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private FakeGuardianServer server;
    private ConfigurationRefresher refresher;
    private ConfigurationStore store;

    @TempDir
    private Path directory;

    @BeforeEach
    void startServer() throws IOException {
        logs.start();
        logger.addAppender(logs);
        server = FakeGuardianServer.start();
        server.publish(SampleFlow.of(1, 10));
    }

    @AfterEach
    void stopEverything() {
        refresher.close();
        server.close();
        // It may still be saving a file.
        waitUntil(() -> !isRefreshThreadAlive());
        logger.detachAppender(logs);
    }

    @Test
    void whenSomethingIsPublished_thenItIsUsedAfterTheNextRefresh() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        assertThat(isEnabled()).isTrue();

        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
    }

    @Test
    void whenServerIsDown_thenLastConfigurationStaysUntilItComesBack() throws ConfigurationLoadException, IOException {
        start(Duration.ofSeconds(5), true);
        int port = server.port();
        server.close();
        waitUntil(() -> messages(Level.WARN).size() == 1);
        assertThat(isEnabled()).isTrue();

        server = FakeGuardianServer.startAt(port);
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
        waitUntil(() -> messages(Level.INFO).contains("The Guardian configuration can be loaded again"));
        assertThat(messages(Level.WARN))
                .singleElement()
                .satisfies(message -> assertThat(message).contains("The last valid one stays in use"));
    }

    @Test
    void whenRefreshIsInvalid_thenLastConfigurationStays() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        server.publish(
                SampleFlow.of(1, 10).with("enabled", "false"),
                SampleFlow.of(2, 20).with("enforcementMode", "\"NEW\""));

        waitUntil(() -> !messages(Level.WARN).isEmpty());

        assertThat(isEnabled()).isTrue();
    }

    @Test
    void whenServerStartsLate_thenFirstLoadIsTriedAgain() throws ConfigurationLoadException {
        server.answerNext(503, "text/plain", "");

        start(Duration.ofSeconds(5), true);

        assertThat(refresher.current()).isPresent();
    }

    @Test
    void whenServerStaysDown_thenStartGivesUp() {
        server.close();

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> start(Duration.ofMillis(600), true))
                .withMessageStartingWith("The connection to ");
    }

    @Test
    void whenCredentialIsRejected_thenStartFailsAtOnce() {
        server.answerNext(401, "application/problem+json", "{}");

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> start(Duration.ofMinutes(5), true));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void whenConfigurationIsNotRequired_thenItIsLoadedLater() throws ConfigurationLoadException {
        server.answerNext(401, "application/problem+json", "{}");

        start(Duration.ZERO, false);

        assertThat(messages(Level.WARN))
                .singleElement()
                .satisfies(message -> assertThat(message).contains("Requests are NOT checked"));
        waitUntil(() -> refresher.current().isPresent());
    }

    @Test
    void whenRefreshHangs_thenReadingAndClosingDoNotWait() throws Exception {
        start(Duration.ofSeconds(5), true);
        CountDownLatch refreshing = new CountDownLatch(1);
        CompletableFuture<Void> connectionClosed = new CompletableFuture<>();
        server.answerNext(exchange -> {
            refreshing.countDown();
            connectionClosed.join();
        });
        refreshing.await();

        long start = System.nanoTime();
        assertThat(refresher.current()).isPresent();
        refresher.close();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(200));

        waitUntil(() -> !isRefreshThreadAlive());
        connectionClosed.complete(null);
        assertThat(messages(Level.WARN)).isEmpty();
    }

    @Test
    void whenVersionCannotBeUsed_thenLogNamesFlowAndProblem() throws ConfigurationLoadException {
        server.publish(SampleFlow.of(1, 10).with("requestMatcher", "\"request.path\""));

        start(Duration.ofSeconds(5), true);

        assertThat(messages(Level.ERROR))
                .containsExactly(
                        "Version 10 of flow \"Flow 1\" (flow 1) cannot be used. An expression of stage"
                                + " \"Create booking\" does not compile: The expression must return true or false but returns dyn");
    }

    @Test
    void whenServerIsDownAtStartup_thenSavedConfigurationIsUsedUntilItComesBack()
            throws ConfigurationLoadException, IOException {
        store = new ConfigurationFile(
                directory.resolve("new/guardian.json"), TestKeys.ring("k1"), FakeGuardianServer.SERVICE_NAME, null);
        start(Duration.ZERO, true);
        refresher.close();
        int port = server.port();
        server.close();

        start(Duration.ZERO, true);

        assertThat(isEnabled()).isTrue();
        assertThat(messages(Level.WARN)).anyMatch(message -> message.contains("0 hours ago"));
        server = FakeGuardianServer.startAt(port);
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));
        waitUntil(() -> !isEnabled());
    }

    @Test
    void whenCredentialIsRejectedAtStartup_thenSavedConfigurationIsNotUsed()
            throws ConfigurationLoadException, IOException {
        store = new ConfigurationFile(
                directory.resolve("guardian.json"), TestKeys.ring("k1"), FakeGuardianServer.SERVICE_NAME, null);
        start(Duration.ZERO, true);
        refresher.close();
        server.answerNext(401, "application/problem+json", "{}");

        assertThatExceptionOfType(ConfigurationLoadException.class).isThrownBy(() -> start(Duration.ZERO, true));
    }

    @Test
    void whenConfigurationCannotBeSaved_thenApplicationStartsWithOneWarning()
            throws ConfigurationLoadException, IOException {
        Path file = Files.createFile(directory.resolve("file"));
        store = new ConfigurationFile(
                file.resolve("guardian.json"), TestKeys.ring("k1"), FakeGuardianServer.SERVICE_NAME, null);

        start(Duration.ZERO, true);
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));
        waitUntil(() -> !isEnabled());

        assertThat(messages(Level.WARN)).singleElement().asString().contains("cannot be saved in " + file);
    }

    private void start(Duration startupTimeout, boolean required) throws ConfigurationLoadException {
        refresher = new ConfigurationRefresher(
                Connections.clientOf(server),
                store,
                new RefreshSettings(INTERVAL, startupTimeout, required, false),
                Clock.systemUTC());
        refresher.start();
    }

    private static boolean isRefreshThreadAlive() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().equals("guardian-configuration"));
    }

    private boolean isEnabled() {
        return refresher.current().orElseThrow().flow(1).orElseThrow().enabled();
    }

    private List<String> messages(Level level) {
        return List.copyOf(logs.list).stream()
                .filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static void waitUntil(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Still waiting after 10 seconds").isLessThan(end);
            LockSupport.parkNanos(1_000_000);
        }
    }
}
