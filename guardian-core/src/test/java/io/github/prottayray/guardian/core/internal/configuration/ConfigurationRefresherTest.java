package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.Connections;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.saved.SavedConfiguration;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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

        server = FakeGuardianServer.startAt(port, SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
        waitUntil(() -> messages(Level.INFO).contains("The Guardian configuration can be loaded again"));
        assertThat(messages(Level.WARN))
                .singleElement()
                .satisfies(message -> assertThat(message).contains("The last valid one stays in use"));
    }

    @Test
    void whenRefreshIsInvalid_thenLastConfigurationStays() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        server.answerNext(200, "application/json", "{\"contractVersion\": \"1\"}");

        waitUntil(() -> !messages(Level.WARN).isEmpty());

        assertThat(isEnabled()).isTrue();
    }

    // Nobody knows which flow it is, so every one of them could be meant.
    @Test
    void whenFlowHasNoId_thenAllFlowsStayAsTheyAre() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        server.answerNext(200, "application/json", """
                {"contractVersion": "1", "snapshotId": "broken", "audienceId": null, "flows": [{"enabled": false}],
                 "environment": {"id": 1, "name": "Development", "type": "DEVELOPMENT"}}""");

        waitUntil(() -> !messages(Level.WARN).isEmpty());

        assertThat(messages(Level.WARN)).singleElement().asString().contains("The configuration cannot be read: ");
        assertThat(isEnabled()).isTrue();
    }

    // Nothing would start the refreshes again.
    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenRefreshHasDefect_thenTheNextOnesStillCome(Runnable defect) throws ConfigurationLoadException {
        AtomicInteger changes = new AtomicInteger();
        create(INTERVAL, Duration.ofSeconds(5), true);
        refresher.tell(configuration -> {
            if (changes.incrementAndGet() == 2) {
                defect.run();
            }
        });
        refresher.start();
        server.publish(SampleFlow.of(1, 10).with("enforcementMode", "\"MONITOR\""));
        waitUntil(() -> !messages(Level.ERROR).isEmpty());

        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
        assertThat(messages(Level.ERROR))
                .singleElement()
                .isEqualTo("Refreshing the Guardian configuration failed unexpectedly");
    }

    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenReportAfterRefreshHasDefect_thenTheNextOnesStillCome(Runnable defect) throws ConfigurationLoadException {
        AtomicInteger reports = new AtomicInteger();
        create(INTERVAL, Duration.ofSeconds(5), true);
        refresher.afterRefresh(configuration -> {
            reports.incrementAndGet();
            defect.run();
            return true;
        });

        refresher.start();

        waitUntil(() -> reports.get() >= 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void whenServerIsBusyAtStartup_thenFirstLoadIsTriedAgainWithoutWarning(int status)
            throws ConfigurationLoadException {
        server.answerNext(status, "application/problem+json", "{\"code\": \"SERVER_BUSY\"}");

        start(Duration.ofSeconds(5), true);

        assertThat(refresher.current()).isPresent();
        assertThat(messages(Level.INFO))
                .anySatisfy(message -> assertThat(message)
                        .contains("asks again in", "answered with status " + status + " SERVER_BUSY"));
        assertThat(messages(Level.WARN)).isEmpty();
        assertThat(messages(Level.ERROR)).isEmpty();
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

        // The answer only comes afterwards, so waiting for it would never end.
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            assertThat(refresher.current()).isPresent();
            refresher.close();
        });

        waitUntil(() -> !isRefreshThreadAlive());
        connectionClosed.complete(null);
        assertThat(messages(Level.WARN)).isEmpty();
    }

    @Test
    void whenConfigurationIsLoaded_thenLogSaysHowManyFlowsItHas() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        assertThat(messages(Level.INFO))
                .singleElement()
                .asString()
                .startsWith("Loaded Guardian configuration ")
                .endsWith(" for environment Development with 1 flow");

        server.publish(SampleFlow.of(1, 10), SampleFlow.of(2, 20));

        waitUntil(() -> messages(Level.INFO).stream()
                .anyMatch(message -> message.endsWith(" for environment Development with 2 flows")));
    }

    @Test
    void whenVersionCannotBeUsed_thenLogNamesFlowAndProblem() throws ConfigurationLoadException {
        server.publish(SampleFlow.of(1, 10).with("requestMatcher", "\"request.path\""));

        start(Duration.ofSeconds(5), true);

        assertThat(messages(Level.ERROR))
                .containsExactly("Version 10 (ID " + SampleFlow.id(10)
                        + ") of flow \"Flow 1\" (ID 1) cannot be used. An expression of stage"
                        + " \"Create booking\" does not compile: The expression must return true or false but returns"
                        + " dyn. There is no older one that can be used, and not even which requests are its"
                        + " stages can be read. NOTHING PROTECTS THEM: they pass unchecked, although the flow is"
                        + " enforced");
    }

    @Test
    void whenNewVersionsCannotBeUsedAtStartup_thenAnOlderOneIsLoadedBeforeTheStartEnds()
            throws ConfigurationLoadException {
        SampleFlow[] flows = versions(10, 11, 12);
        for (int i = 0; i < 2; i++) {
            flows[i] = flows[i].with("requires", "[\"SOMETHING_NEW\"]");
        }
        server.publish(flows);

        start(Duration.ofHours(1), Duration.ofSeconds(5), true);

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(messages(Level.ERROR))
                .hasSize(2)
                .anySatisfy(message -> assertThat(message)
                        .startsWith("Version 12 ")
                        .endsWith("New runs go on with an older version, so the flow still protects its requests"));
    }

    @Test
    void whenApplicationStartsWithSavedFlows_thenAnOlderVersionStillGoesOn() throws ConfigurationLoadException {
        Path path = directory.resolve("guardian.json");
        store = file(path);
        SampleFlow[] flows = versions(10, 11, 12);
        for (int i = 0; i < 2; i++) {
            flows[i] = flows[i].with("requires", "[\"SOMETHING_NEW\"]");
        }
        server.publish(flows);
        start(Duration.ofSeconds(5), true);
        waitUntil(() -> Files.exists(path));
        refresher.close();
        server.close();

        start(Duration.ZERO, true);

        assertThat(versionForNewRuns()).contains(10L);
    }

    // The server waits until it hears that this instance has the version, so this must not take a whole interval.
    @Test
    void whenVersionWaits_thenItIsConfirmedAtOnceAndOnlyOnce() throws ConfigurationLoadException {
        List<Optional<Long>> reported = new CopyOnWriteArrayList<>();
        createWithoutOwnRefreshes();
        refresher.afterRefresh(configuration -> reported.add(versionForNewRuns()));
        refresher.start();
        server.publish(waiting(11, 10));

        refresher.refreshSoon();

        waitUntil(() -> server.requests().size() == 5);
        assertThat(server.requests().subList(2, 5))
                .extracting(FakeGuardianServer.Request::uri, FakeGuardianServer.Request::status)
                .containsExactly(
                        tuple("/sdk/v1/flows", 200),
                        tuple("/sdk/v1/flow-versions?ids=" + SampleFlow.id(11), 200),
                        tuple("/sdk/v1/flows", 304));
        waitUntil(() -> reported.size() == 2);
        assertThat(versionForNewRuns()).contains(10L);
        assertThat(server.requests()).as("no further request").hasSize(5);
    }

    // For example, a proxy can remove the header with which an instance confirms.
    @Test
    void whenServerNeverHearsThatVersionIsThere_thenInstanceDoesNotKeepAsking() throws Exception {
        server.publish(waiting(11, 10));
        createWithoutOwnRefreshes();
        refresher.start();
        for (int i = 0; i < 3; i++) {
            server.answerNext(exchange -> respondWithSettings(exchange, waiting(11, 10)));
        }

        refresher.refreshSoon();

        waitUntil(() -> refresher.history().successes() == 3);
        Thread.sleep(2_500);
        assertThat(refresher.history().successes()).isEqualTo(3);
    }

    @Test
    void whenSameVersionWaitsAgainAfterCancelling_thenItIsConfirmedAgain() throws ConfigurationLoadException {
        create(Duration.ofHours(1), Duration.ofSeconds(5), true);
        ConfigurationLoader loader =
                new ConfigurationLoader(Connections.clientOf(server), List.of(), false, Set.of(), Clock.systemUTC());
        SampleFlow[] waiting = waiting(11, 10);
        server.publish(waiting);
        loader.load();
        assertThat(loader.hasToConfirm()).isTrue();
        loader.load();
        assertThat(loader.hasToConfirm()).isFalse();

        server.publish(SampleFlow.of(1, 10));
        loader.load();
        assertThat(loader.hasToConfirm()).isTrue();

        server.publish(waiting);
        loader.load();
        assertThat(loader.hasToConfirm()).isTrue();
        loader.disconnect();
    }

    @Test
    void whenVersionStartedElsewhere_thenThisInstanceAsksOnceForTheseSettings() throws ConfigurationLoadException {
        server.publish(waiting(11, 10));
        createWithoutOwnRefreshes();
        refresher.start();
        String snapshotId = refresher.current().orElseThrow().snapshotId();
        server.publish(started(11, 10));

        for (int i = 0; i < 100; i++) {
            refresher.versionStartedElsewhere(snapshotId);
        }

        waitUntil(() -> refresher.history().successes() == 2);
        assertThat(versionForNewRuns()).contains(11L);
    }

    @Test
    void whenApplicationStartsWithSavedFlowsInWhichVersionWaits_thenItStillWaitsUntilServerAnswers()
            throws ConfigurationLoadException, IOException {
        store = file(directory.resolve("guardian.json"));
        server.publish(waiting(11, 10));
        start(Duration.ZERO, true);
        refresher.close();
        int port = server.port();
        server.close();

        start(Duration.ZERO, true);

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(loadedVersions()).containsExactlyInAnyOrder(10L, 11L);
        assertThat(refresher.askedAt()).as("nobody knows what is new").isEqualTo(Instant.MIN);

        server = FakeGuardianServer.startAt(port, started(11, 10));
        waitUntil(() -> versionForNewRuns().equals(Optional.of(11L)));
    }

    // Before, the settings had a time from which on new runs use the published version. All versions are in the copy.
    @Test
    void whenSavedFlowsHaveTheFormatFromBefore_thenApplicationStillStarts() throws Exception {
        ConfigurationStore file = file(directory.resolve("guardian.json"));
        store = file;
        server.publish(started(11, 10));
        start(Duration.ZERO, true);
        refresher.close();
        server.close();
        SavedConfiguration saved = file.load().orElseThrow();
        DeliveredSettings settings = saved.settings();
        Map<String, Object> flow = new LinkedHashMap<>(settings.flows().get(0).values());
        flow.remove("nextVersionId");
        flow.put("effectiveAt", "2099-01-01T00:00:00Z");
        file.save(new SavedConfiguration(
                new DeliveredSettings(
                        settings.snapshotId(),
                        settings.environment(),
                        settings.audienceId(),
                        List.of(JsonObject.read(JsonWriter.write(flow))),
                        settings.clockDifference()),
                saved.versions(),
                saved.savedAt(),
                true));

        start(Duration.ZERO, true);

        assertThat(versionForNewRuns()).contains(11L);
    }

    @Test
    void whenWaitingVersionCannotBeUsedHere_thenLogWarnsAndSaysThatNothingChanges() throws ConfigurationLoadException {
        SampleFlow[] flows = waiting(11, 10);
        flows[0] = flows[0].with("requires", "[\"SOMETHING_NEW\"]");
        server.publish(flows);

        start(Duration.ofHours(1), Duration.ofSeconds(5), true);

        assertThat(versionForNewRuns()).contains(10L);
        assertThat(messages(Level.ERROR)).isEmpty();
        assertThat(messages(Level.WARN))
                .singleElement()
                .asString()
                .startsWith("Version 11 ")
                .contains("It does not start before this application can use it")
                .endsWith("Until then, nothing changes for requests");
    }

    @Test
    void whenOnlyWaitingVersionNeedsRedis_thenLogWarnsUntilItStarts() throws ConfigurationLoadException {
        FlowBuilder waiting =
                FlowBuilder.flow(1).stage("book", "storagePolicy", "SERVER").stage("pay");
        server.publish(waiting.version(11, 10).waiting(11).build(), SampleFlow.of(1, 10));
        start(Duration.ofHours(1), Duration.ofSeconds(5), true);
        assertThat(messages(Level.ERROR)).isEmpty();
        assertThat(messages(Level.WARN))
                .singleElement()
                .asString()
                .contains("A new version waits for this application", "stage \"book\"", "Set guardian.redis.url");

        server.publish(waiting.version(11, 11).waiting(11).build().with("nextVersionId", "null"));
        refresher.refreshSoon();

        waitUntil(() -> !messages(Level.ERROR).isEmpty());
        assertThat(messages(Level.ERROR))
                .singleElement()
                .asString()
                .startsWith("Guardian cannot protect [stage \"book\"");
    }

    private static SampleFlow[] waiting(long next, long published) {
        return new SampleFlow[] {
            SampleFlow.of(1, next).with("publishedVersionId", published).with("nextVersionId", next),
            SampleFlow.of(1, published)
        };
    }

    private static SampleFlow[] started(long published, long previous) {
        return new SampleFlow[] {
            SampleFlow.of(1, published).with("previousVersionId", previous), SampleFlow.of(1, previous)
        };
    }

    private Optional<Long> versionForNewRuns() {
        return refresher
                .current()
                .flatMap(configuration -> configuration.flow(1))
                .flatMap(flow -> flow.versionForNewRuns())
                .map(FlowVersion::number);
    }

    @Test
    void whenServerIsDownAtStartup_thenSavedConfigurationIsUsedUntilItComesBack()
            throws ConfigurationLoadException, IOException {
        store = file(directory.resolve("new/guardian.json"));
        start(Duration.ZERO, true);
        refresher.close();
        int port = server.port();
        server.close();

        start(Duration.ZERO, true);

        assertThat(isEnabled()).isTrue();
        assertThat(messages(Level.ERROR))
                .singleElement()
                .asString()
                .contains("no flows, so it uses those that were saved in " + directory, ", 0 hours ago")
                .contains("The connection to ", "Check that guardian-server is running");
        server = FakeGuardianServer.startAt(port, SampleFlow.of(1, 10).with("enabled", "false"));
        waitUntil(() -> !isEnabled());
    }

    // Only possible when two environments use the same key. The log has to say it, and the right flows have to come.
    @Test
    void whenSavedFlowsAreFromAnotherEnvironment_thenLogNamesItAndServerCorrectsIt() throws Exception {
        ConfigurationStore file = file(directory.resolve("guardian.json"));
        store = file;
        start(Duration.ZERO, true);
        refresher.close();
        SavedConfiguration saved = file.load().orElseThrow();
        DeliveredSettings settings = saved.settings();
        String production = "{\"id\": 7, \"name\": \"Production\", \"type\": \"PRODUCTION\"}";
        file.save(new SavedConfiguration(
                new DeliveredSettings(
                        settings.snapshotId(),
                        JsonObject.read(production.getBytes(StandardCharsets.UTF_8)),
                        settings.audienceId(),
                        settings.flows(),
                        settings.clockDifference()),
                saved.versions(),
                saved.savedAt(),
                true));
        useNewServer(SampleFlow.of(1, 10));
        server.answerNext(503, "text/plain", "");

        start(Duration.ZERO, true);

        assertThat(messages(Level.ERROR)).singleElement().asString().contains("the environment \"Production\" (ID 7)");
        waitUntil(() -> refresher.current().orElseThrow().environment().id() == 1);
        waitUntil(() -> messages(Level.ERROR).size() == 2);
        assertThat(messages(Level.ERROR).get(1))
                .contains(
                        "saved flows of the environment \"Production\" (ID 7), but it belongs to \"Development\" (ID 1)");
    }

    static Stream<Arguments> answersWithoutFlows() {
        String unknownContract = "{\"contractVersion\": \"2\"}";
        return Stream.of(
                Arguments.of(401, "application/problem+json", "{}", Reason.REJECTED, "exact reason"),
                Arguments.of(503, "text/plain", "", Reason.UNAVAILABLE, "Look at the log of guardian-server"),
                Arguments.of(404, "text/html", "", Reason.WRONG_ADDRESS, "Set guardian.server-url"),
                Arguments.of(200, "text/html", "", Reason.WRONG_ADDRESS, "Set guardian.server-url"),
                Arguments.of(200, "application/json", "[]", Reason.INVALID_ANSWER, "no proxy changes"),
                Arguments.of(200, "application/json", unknownContract, Reason.UNSUPPORTED_CONTRACT, "same version"));
    }

    // Also when the credential was revoked: Guardian must never be the reason why an application is down.
    @ParameterizedTest(name = "{3}")
    @MethodSource("answersWithoutFlows")
    void whenServerGivesNoFlowsAtStartup_thenSavedOnesAreUsedAndLogSaysWhatToDo(
            int status, String contentType, String body, Reason reason, String advice)
            throws ConfigurationLoadException {
        store = file(directory.resolve("guardian.json"));
        start(Duration.ZERO, true);
        refresher.close();
        useNewServer(SampleFlow.of(1, 10).with("enabled", "false"));
        server.answerNext(status, contentType, body);

        start(Duration.ofHours(1), Duration.ZERO, true);

        assertThat(messages(Level.ERROR)).singleElement().asString().contains("those that were saved in", advice);
        assertThat(refresher.history().lastFailure()).contains(reason);
        assertThat(isEnabled()).isTrue();
        refresher.refreshSoon();
        waitUntil(() -> !isEnabled());
        waitUntil(() -> refresher.history().lastFailure().isEmpty());
    }

    @Test
    void whenGuardianHasDefectAtStartup_thenSavedConfigurationIsUsed() throws ConfigurationLoadException {
        store = file(directory.resolve("guardian.json"));
        start(Duration.ZERO, true);
        refresher.close();

        refresher = new ConfigurationRefresher(
                new BrokenDelivery(),
                Stream.ofNullable(store).toList(),
                new RefreshSettings(INTERVAL, Duration.ZERO, true, false, Set.of()),
                Clock.systemUTC());
        refresher.start();

        assertThat(isEnabled()).isTrue();
        assertThat(refresher.history().lastFailure()).contains(Reason.DEFECT);
    }

    private static final class BrokenDelivery implements ConfigurationDelivery {

        @Override
        public String serviceName() {
            return FakeGuardianServer.SERVICE_NAME;
        }

        @Override
        public Optional<DeliveredSettings> loadSettings(String completeSnapshotId) {
            throw new IllegalStateException("This is a defect");
        }

        @Override
        public List<JsonObject> loadVersions(List<UUID> ids) {
            throw new IllegalStateException("This is a defect");
        }

        @Override
        public void disconnect() {}
    }

    @Test
    void whenServerStaysDownAndFlowsAreSaved_thenStartOnlyWaitsTenSeconds() throws ConfigurationLoadException {
        store = file(directory.resolve("guardian.json"));
        start(Duration.ZERO, true);
        refresher.close();
        server.close();
        FastClock clock = new FastClock();
        Instant begin = clock.instant();

        refresher = new ConfigurationRefresher(
                Connections.clientOf(server),
                Stream.ofNullable(store).toList(),
                new RefreshSettings(INTERVAL, Duration.ofMinutes(5), true, false, Set.of()),
                clock);
        refresher.start();

        assertThat(isEnabled()).isTrue();
        assertThat(refresher.history().failures(Reason.UNREACHABLE))
                .as("attempts")
                .isGreaterThan(1);
        assertThat(Duration.between(begin, clock.instant())).isLessThan(Duration.ofMinutes(1));
    }

    // Its time passes ten times as fast, so that a test does not have to wait.
    private static final class FastClock extends Clock {

        private static final int FACTOR = 10;
        private final long begin = System.nanoTime();

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.parse("2026-12-26T12:00:00Z").plusNanos((System.nanoTime() - begin) * FACTOR);
        }
    }

    @Test
    void whenServerAnswersTheSecondTime_thenSavedConfigurationIsNotUsed() throws ConfigurationLoadException {
        store = file(directory.resolve("guardian.json"));
        start(Duration.ZERO, true);
        refresher.close();
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));
        server.answerNext(503, "text/plain", "");

        start(Duration.ofSeconds(5), true);

        assertThat(isEnabled()).isFalse();
        assertThat(messages(Level.ERROR)).isEmpty();
    }

    @Test
    void whenSavedConfigurationCannotBeUsed_thenServerIsAskedAgainAndLogSaysItOnce() throws Exception {
        store = file(Files.writeString(directory.resolve("guardian.json"), "nonsense"));
        for (int i = 0; i < 2; i++) {
            server.answerNext(503, "text/plain", "");
        }

        start(Duration.ofSeconds(5), true);

        assertThat(isEnabled()).isTrue();
        assertThat(messages(Level.WARN)).singleElement().asString().contains("cannot be used");
    }

    @Test
    void whenConfigurationCannotBeSaved_thenApplicationStartsWithOneWarning()
            throws ConfigurationLoadException, IOException {
        Path file = Files.createFile(directory.resolve("file"));
        store = file(file.resolve("guardian.json"));

        start(Duration.ZERO, true);
        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));
        waitUntil(() -> !isEnabled());

        assertThat(messages(Level.WARN)).singleElement().asString().contains("cannot be saved in " + file);
    }

    @Test
    void whenRunsStillUseOlderVersions_thenTheyAreLoadedAfterTheStart() throws ConfigurationLoadException {
        server.publish(versions(10, 11, 12));

        start(Duration.ofSeconds(5), true);

        waitUntil(() -> server.requests().size() >= 5);
        // The settings are only confirmed with If-None-Match when all versions are there.
        assertThat(server.requests().subList(0, 5))
                .extracting(FakeGuardianServer.Request::uri, FakeGuardianServer.Request::status)
                .containsExactly(
                        tuple("/sdk/v1/flows", 200),
                        tuple("/sdk/v1/flow-versions?ids=" + SampleFlow.id(12) + "," + SampleFlow.id(11), 200),
                        tuple("/sdk/v1/flows", 200),
                        tuple("/sdk/v1/flow-versions?ids=" + SampleFlow.id(10), 200),
                        tuple("/sdk/v1/flows", 304));
        assertThat(loadedVersions()).containsExactlyInAnyOrder(10L, 11L, 12L);
    }

    @Test
    void whenOnlySettingChanges_thenVersionIsNotLoadedAgain() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        FlowVersion before = version(10);

        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
        assertThat(version(10)).isSameAs(before);
    }

    @Test
    void whenRequestNeedsOlderVersion_thenItIsLoadedAtOnce() throws ConfigurationLoadException {
        server.publish(versions(10, 11, 12));
        start(Duration.ofHours(1), Duration.ofSeconds(5), true);

        refresher.refreshSoon();

        waitUntil(() -> loadedVersions().contains(10L));
    }

    @Test
    void whenThereAreManyOlderVersions_thenTheyAreLoadedInParts() throws ConfigurationLoadException {
        server.publish(versions(LongStream.rangeClosed(1, 250).toArray()));

        start(Duration.ofSeconds(5), true);

        waitUntil(() -> loadedVersions().size() == 250);
    }

    @Test
    void whenNoRunCanHaveVersionAnyMore_thenItIsForgotten() throws ConfigurationLoadException {
        server.publish(versions(10, 11, 12));
        start(Duration.ofSeconds(5), true);
        waitUntil(() -> loadedVersions().contains(10L));

        server.publish(versions(11, 12));

        waitUntil(() -> !loadedVersions().contains(10L));
    }

    @Test
    void whenFlowIsPublishedDuringTheLoad_thenSettingsAreLoadedAgain() throws ConfigurationLoadException {
        AtomicInteger answers = new AtomicInteger();
        server.answerNext(exchange -> {
            answers.incrementAndGet();
            respondWithSettings(exchange, SampleFlow.of(1, 9));
        });

        start(Duration.ZERO, true);

        assertThat(answers).hasValue(1);
        assertThat(loadedVersions()).containsExactly(10L);
    }

    @Test
    void whenVersionsCannotBeLoaded_thenLastConfigurationStaysComplete() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        Configuration before = refresher.current().orElseThrow();
        server.failForVersions(true);
        server.publish(SampleFlow.of(1, 11).with("enforcementMode", "\"MONITOR\""));

        waitUntil(() -> !messages(Level.WARN).isEmpty());
        // Not even the new mode applies, because it came together with a version that is missing.
        assertThat(refresher.current()).containsSame(before);

        server.failForVersions(false);
        waitUntil(() -> loadedVersions().equals(Set.of(11L)));
    }

    @Test
    void whenNewVersionCannotBeRead_thenLastConfigurationStaysComplete() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        Configuration before = refresher.current().orElseThrow();
        server.answerNext(exchange -> respondWithSettings(exchange, SampleFlow.of(1, 11)));
        server.answerNext(200, "application/json", "{\"items\": [{\"id\": \"no UUID\"}]}");

        waitUntil(() -> !messages(Level.WARN).isEmpty());

        assertThat(messages(Level.WARN)).singleElement().asString().contains("The configuration cannot be read: ");
        assertThat(refresher.current()).containsSame(before);
    }

    @Test
    void whenOlderVersionCannotBeRead_thenItIsLoadedLater() throws ConfigurationLoadException {
        server.publish(versions(10, 11, 12));
        start(Duration.ofHours(1), Duration.ofSeconds(5), true);
        server.answerNext(exchange -> respondWithSettings(exchange, versions(10, 11, 12)));
        server.answerNext(200, "application/json", "{\"items\": [{\"id\": \"no UUID\"}]}");

        refresher.refreshSoon();

        waitUntil(() -> messages(Level.WARN).stream().anyMatch(text -> text.contains("cannot be read: ")));
        assertThat(loadedVersions()).containsExactlyInAnyOrder(11L, 12L);
        refresher.refreshSoon();
        waitUntil(() -> loadedVersions().contains(10L));
    }

    @Test
    void whenVersionStaysMissing_thenLoadGivesUp() {
        for (int i = 0; i < 3; i++) {
            server.answerNext(exchange -> respondWithSettings(exchange, SampleFlow.of(1, 9)));
            server.answerNext(200, "application/json", "{\"items\": []}");
        }

        assertThatExceptionOfType(ConfigurationLoadException.class)
                .isThrownBy(() -> start(Duration.ZERO, true))
                .satisfies(exception -> assertThat(exception.getReason()).isEqualTo(Reason.SETTINGS_CHANGED));
    }

    @Test
    void whenConfigurationIsSaved_thenItHasTheOlderVersionsToo() throws ConfigurationLoadException {
        Path path = directory.resolve("guardian.json");
        store = file(path);
        server.publish(versions(10, 11, 12));
        start(Duration.ofSeconds(5), true);
        waitUntil(() -> Files.exists(path));
        refresher.close();
        server.close();

        start(Duration.ZERO, true);

        assertThat(loadedVersions()).containsExactlyInAnyOrder(10L, 11L, 12L);
    }

    @Test
    void whenSavingFails_thenItIsTriedAgain() throws ConfigurationLoadException {
        AtomicInteger attempts = new AtomicInteger();
        store = new ConfigurationStore() {
            @Override
            public void save(SavedConfiguration configuration) throws IOException {
                if (attempts.incrementAndGet() < 3) {
                    throw new IOException("There is no space");
                }
            }

            @Override
            public Optional<SavedConfiguration> load() {
                return Optional.empty();
            }
        };

        start(Duration.ofSeconds(5), true);

        waitUntil(() -> attempts.get() == 3);
        assertThat(messages(Level.WARN)).hasSize(1);
    }

    @Test
    void whenRefreshesSucceedAndFail_thenHistoryKnowsBoth() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        RefreshHistory history = refresher.history();
        waitUntil(() -> history.successes() > 1);
        assertThat(history.lastFailure()).isEmpty();

        server.close();
        waitUntil(() -> history.failures(Reason.UNREACHABLE) > 1);

        Instant upToDateAt = history.upToDateAt().orElseThrow();
        assertThat(upToDateAt).isBefore(Instant.now());
        assertThat(history.lastFailure()).contains(Reason.UNREACHABLE);
        assertThat(history.failures(Reason.REJECTED)).isZero();
    }

    @Test
    void whenThereWasNeverConfiguration_thenHistoryHasNoTime() throws ConfigurationLoadException {
        server.close();

        start(Duration.ZERO, false);

        assertThat(refresher.history().upToDateAt()).isEmpty();
        assertThat(refresher.history().lastFailure()).contains(Reason.UNREACHABLE);
    }

    @Test
    void whenApplicationStartsWithSavedConfiguration_thenHistoryKnowsWhenItWasSaved()
            throws ConfigurationLoadException {
        Instant savedAt = Instant.parse("2026-01-01T00:00:00Z");
        AtomicReference<SavedConfiguration> saved = new AtomicReference<>();
        store = new ConfigurationStore() {
            @Override
            public void save(SavedConfiguration configuration) {
                saved.set(new SavedConfiguration(configuration.settings(), configuration.versions(), savedAt, true));
            }

            @Override
            public Optional<SavedConfiguration> load() {
                return Optional.of(saved.get());
            }
        };
        start(Duration.ofSeconds(5), true);
        waitUntil(() -> saved.get() != null);
        refresher.close();
        server.close();

        start(Duration.ZERO, true);

        assertThat(refresher.history().upToDateAt()).contains(savedAt);
    }

    @Test
    void whenApplicationStartsAgain_thenChangesArriveAgain() throws ConfigurationLoadException {
        start(Duration.ofSeconds(5), true);
        refresher.close();
        refresher.refreshSoon();
        refresher.start();

        server.publish(SampleFlow.of(1, 10).with("enabled", "false"));

        waitUntil(() -> !isEnabled());
    }

    @Test
    void whenServerIsDownAndApplicationStartsAgain_thenLastConfigurationStays() throws ConfigurationLoadException {
        start(Duration.ZERO, true);
        refresher.close();
        server.close();

        refresher.start();

        assertThat(isEnabled()).isTrue();
    }

    @Test
    void whenRefresherIsClosed_thenNoThreadOfItsConnectionsStays() throws ConfigurationLoadException {
        Set<Thread> before = connectionThreads();
        start(Duration.ofSeconds(5), true);
        assertThat(connectionThreads()).isNotEqualTo(before);

        refresher.close();

        // Something that still holds the refresher, as devtools does, must not keep them.
        waitUntil(() -> {
            System.gc();
            return before.containsAll(connectionThreads());
        });
    }

    // The refresh that is running still wants to load the older version, and gets a new connection for that.
    @Test
    void whenRefresherIsClosedBetweenTwoRequests_thenNoThreadOfItsConnectionsStays() throws ConfigurationLoadException {
        Set<Thread> before = connectionThreads();
        CountDownLatch closed = new CountDownLatch(1);
        create(INTERVAL, Duration.ofSeconds(5), true);
        refresher.start();
        refresher.tell(configuration -> {
            refresher.close();
            closed.countDown();
        });

        server.publish(versions(8, 11, 12));

        waitUntil(() -> closed.getCount() == 0);
        waitUntil(() -> {
            System.gc();
            return before.containsAll(connectionThreads());
        });
    }

    private static Set<Thread> connectionThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().endsWith("SelectorManager"))
                .collect(Collectors.toSet());
    }

    private static SampleFlow[] versions(long... ids) {
        long published = ids[ids.length - 1];
        // The newest one comes first, as guardian-server delivers them.
        return LongStream.of(ids)
                .boxed()
                .sorted(Comparator.reverseOrder())
                .map(id -> SampleFlow.of(1, id)
                        .with("publishedVersionId", published)
                        .with("previousVersionId", published - 1))
                .toArray(SampleFlow[]::new);
    }

    private static void respondWithSettings(HttpExchange exchange, SampleFlow... flows) throws IOException {
        byte[] body = """
                {"contractVersion": "1", "snapshotId": "old", "deliveredAt": "2026-12-25T12:00:00Z",
                 "environment": {"id": 1, "name": "Development", "type": "DEVELOPMENT"}, "flows": [%s]}
                """.formatted(SampleFlow.settings(List.of(flows)).get(0)).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }

    private FlowVersion version(long id) {
        return refresher
                .current()
                .orElseThrow()
                .flow(1)
                .orElseThrow()
                .version(SampleFlow.id(id))
                .orElseThrow();
    }

    private Set<Long> loadedVersions() {
        return refresher.current().orElseThrow().flow(1).orElseThrow().versions().values().stream()
                .map(FlowVersion::number)
                .collect(Collectors.toSet());
    }

    // The last request of a closed refresher can arrive late, and would take the answer that is for the next one.
    private void useNewServer(SampleFlow flow) {
        server.close();
        try {
            server = FakeGuardianServer.start();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        server.publish(flow);
    }

    private void start(Duration startupTimeout, boolean required) throws ConfigurationLoadException {
        start(INTERVAL, startupTimeout, required);
    }

    private void start(Duration interval, Duration startupTimeout, boolean required) throws ConfigurationLoadException {
        create(interval, startupTimeout, required);
        refresher.start();
    }

    private void create(Duration interval, Duration startupTimeout, boolean required) {
        refresher = new ConfigurationRefresher(
                Connections.clientOf(server),
                Stream.ofNullable(store).toList(),
                new RefreshSettings(interval, startupTimeout, required, false, Set.of()),
                Clock.systemUTC());
    }

    // Its first refresh would come at any moment. Here it comes after 10 seconds, so only other reasons count.
    private void createWithoutOwnRefreshes() {
        refresher = new ConfigurationRefresher(
                Connections.clientOf(server),
                List.of(),
                new RefreshSettings(Duration.ofHours(1), Duration.ofSeconds(5), true, false, Set.of()),
                new Timing(Clock.systemUTC(), () -> -1L, Timing::newExecutor));
    }

    private static ConfigurationStore file(Path path) {
        return new ConfigurationFile(
                path,
                new ConfigurationFormat(
                        TestKeys.ring("k1"), FakeGuardianServer.SERVICE_NAME, null, FakeGuardianServer.CREDENTIAL_ID));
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
