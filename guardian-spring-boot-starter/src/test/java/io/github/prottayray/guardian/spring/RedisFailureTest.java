package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.BrokenNetwork;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.ContentCachingResponseWrapper;

// Whatever happens to Redis, only the stages that need it notice.
@ExtendWith(OutputCaptureExtension.class)
class RedisFailureTest {

    private static final List<SampleFlow> FLOWS = List.of(
            flow(1).stage("bookings")
                    .stage("payments", "storagePolicy", "SERVER")
                    .stage("echo")
                    .build(),
            flow(4).stage("purchases")
                    .stage("refunds", "storagePolicy", "SERVER")
                    .stage("receipts")
                    .build(),
            flow(2).stage("context-only-bookings")
                    .stage("context-only-payments")
                    .build(),
            flow(3).mode("MONITOR")
                    .stage("monitored-bookings", "storagePolicy", "SERVER")
                    .stage("monitored-payments")
                    .build());
    // More than Tomcat has threads, so requests that wait for Redis would keep all others waiting.
    private static final int IMPATIENT_USERS = 100;
    private static final String ENOUGH_ON_A_BUSY_COMPUTER = "guardian.redis.timeout=1s";
    private static final String FEW_THREADS = "server.tomcat.threads.max=20";
    private static final Duration NORMAL = Duration.ofMillis(500);
    private static final Duration LONG_OUTAGE = Duration.ofSeconds(20);
    // The longest pause between two attempts, and some time for a busy computer.
    private static final Duration LONGEST_RECOVERY = Duration.ofSeconds(8);

    private RedisServer redis;
    private BrokenNetwork network;

    @BeforeEach
    void startRedis() throws IOException {
        ChangingHandler.change = () -> {};
        redis = RedisServer.start("--maxmemory", "8mb", "--maxmemory-policy", "noeviction");
        network = new BrokenNetwork(redis.host(), redis.port());
    }

    @AfterEach
    void stopRedis() throws IOException {
        network.close();
        redis.close();
    }

    enum Failure {
        GONE,
        SLOW,
        SILENT,
        FULL
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void whenRedisFails_thenOnlyItsStagesAreBlockedAndEverythingElseStaysFast(Failure failure)
            throws InterruptedException {
        try (TestApplication application = start()) {
            Browser user = application.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.copy().post("/payments").statusCode()).isEqualTo(200);
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);

            begin(failure);
            ExecutorService impatient = Executors.newFixedThreadPool(IMPATIENT_USERS);
            List<Integer> blocked = Collections.synchronizedList(new ArrayList<>());
            for (int number = 0; number < IMPATIENT_USERS * 10; number++) {
                Browser copy = user.copy();
                impatient.execute(() -> blocked.add(copy.post("/payments").statusCode()));
            }
            // The first ones may wait until the pause begins.
            waitUntil(() -> blocked.size() > IMPATIENT_USERS);
            List<String> slow = slowOtherRequests(application);
            impatient.shutdownNow();

            assertThat(slow).isEmpty();
            assertThat(blocked).containsOnly(503);

            end(failure);
            waitUntil(() -> isPaid(application));
        }
    }

    // A new run, because Redis may have locked the old one while nobody heard its answer.
    private static boolean isPaid(TestApplication application) {
        Browser user = application.newBrowser();
        user.post("/bookings");
        return user.post("/payments").statusCode() == 200;
    }

    private static List<String> slowOtherRequests(TestApplication application) {
        Browser user = application.newBrowser();
        List<String> slow = new ArrayList<>();
        long start = System.nanoTime();
        for (int round = 0; round < 50; round++) {
            for (String path : List.of(
                    "/stream",
                    "/context-only-bookings",
                    "/context-only-payments",
                    "/bookings",
                    "/monitored-bookings",
                    "/monitored-payments")) {
                long begin = System.nanoTime();
                HttpResponse<String> response = user.post(path);
                Duration time = Duration.ofNanos(System.nanoTime() - begin);
                if (time.compareTo(NORMAL) >= 0) {
                    slow.add(path + " took " + time.toMillis() + " ms, "
                            + Duration.ofNanos(begin - start).toMillis() + " ms after the first request");
                }
                assertThat(response.statusCode()).as(path).isEqualTo(200);
            }
        }
        return slow;
    }

    private void begin(Failure failure) {
        switch (failure) {
            case GONE -> network.cut();
            case SLOW -> network.delay(3_000);
            case SILENT -> network.swallow();
            case FULL -> redis.cli("CONFIG", "SET", "maxmemory", "1");
            default -> throw new IllegalArgumentException(failure.name());
        }
    }

    private void end(Failure failure) {
        network.repair();
        if (failure == Failure.FULL) {
            redis.cli("CONFIG", "SET", "maxmemory", "8mb");
        }
    }

    @Test
    void whenRedisGetsFullWhileTheHandlerRuns_thenItsWorkIsStillSaved() {
        try (TestApplication application = start(ChangingHandler.class)) {
            Browser user = application.newBrowser();
            user.post("/purchases");
            ChangingHandler.change = () -> redis.cli("CONFIG", "SET", "maxmemory", "1");

            assertThat(user.post("/refunds").statusCode()).isEqualTo(200);

            ChangingHandler.change = () -> {};
            redis.cli("CONFIG", "SET", "maxmemory", "8mb");
            assertThat(user.post("/refunds").body()).contains("FLOW_VIOLATION");
            assertThat(user.post("/receipts").statusCode()).isEqualTo(200);
        }
    }

    @Test
    void whenRedisForgotTheScripts_thenBlockedRequestReleasesItsRunBeforeTheNextOne() {
        try (TestApplication application = start()) {
            Browser user = application.newBrowser();
            user.post("/bookings");
            assertThat(user.post("/payments").statusCode()).isEqualTo(200);
            redis.cli("SCRIPT", "FLUSH");
            network.delay(100);

            assertThat(user.post("/payments").body()).contains("FLOW_VIOLATION");
            assertThat(user.post("/echo").statusCode()).isEqualTo(200);
        }
    }

    // For example when a server stops. The stage must not pass, and must be possible again afterwards.
    @Test
    void whenRequestIsInterrupted_thenItsStageIsBlockedAndTheRunStaysFree() {
        try (TestApplication application = start(Interrupting.class)) {
            Browser user = application.newBrowser();
            user.post("/bookings");
            Interrupting.isActive = true;

            HttpResponse<String> response = user.post("/payments");

            assertThat(Interrupting.isStillInterrupted).isTrue();
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).contains("FLOW_UNAVAILABLE");
            assertThat(user.post("/payments").statusCode()).isEqualTo(200);
        }
    }

    @Test
    void whenRedisIsLostWhileTheHandlerRuns_thenUserGetsTheResponseAndLogHasAnError(CapturedOutput output) {
        try (TestApplication application = start(ChangingHandler.class)) {
            Browser user = application.newBrowser();
            user.post("/purchases");
            ChangingHandler.change = network::cut;

            assertThat(user.post("/refunds").body()).isEqualTo("Done");

            assertThat(output).contains("The run could not be saved after stage \"refunds\"");
            ChangingHandler.change = () -> {};
            network.repair();
            assertThat(user.post("/receipts").statusCode()).isNotEqualTo(200);
        }
    }

    @Test
    void whenConnectionDiesSilently_thenGuardianOpensNewOne() {
        try (TestApplication application = start()) {
            Browser user = application.newBrowser();
            user.post("/bookings");
            assertThat(user.copy().post("/payments").statusCode()).isEqualTo(200);
            int before = network.connections();

            network.killSilently();

            // Without a new connection, this would take as long as the operating system waits: about 15 minutes.
            waitUntil(() -> isPaid(application));
            assertThat(network.connections()).isGreaterThan(before);
        }
    }

    // Long enough that pauses which double each time would last over 10 seconds more.
    @Test
    void whenRedisWasAwayForLong_thenItsStagesWorkSoonAfterItIsBackAndLogStaysShort(CapturedOutput output)
            throws InterruptedException {
        try (TestApplication application = start()) {
            assertThat(isPaid(application)).isTrue();
            network.cut();
            long end = System.nanoTime() + LONG_OUTAGE.toNanos();
            while (System.nanoTime() < end) {
                assertThat(isPaid(application)).isFalse();
                Thread.sleep(100);
            }

            network.repair();
            long back = System.nanoTime();
            waitUntil(() -> isPaid(application));

            assertThat(Duration.ofNanos(System.nanoTime() - back)).isLessThan(LONGEST_RECOVERY);
            // One for each way in which the network ends a connection, and not one for each attempt.
            assertThat(output.getAll().split("Guardian tries again every 5 seconds", -1).length - 1)
                    .as("warnings of Guardian")
                    .isBetween(1, 3);
            assertThat(output.getAll().split("Cannot reconnect", -1).length - 1)
                    .as("warnings of Lettuce")
                    .isLessThanOrEqualTo(1);
        }
    }

    // As when a managed Redis fails over: its name leads to another server, and nobody closes the connection.
    @Test
    void whenMasterBecomesReplica_thenGuardianConnectsToTheNewOne() {
        try (RedisServer next = RedisServer.start();
                TestApplication application = start()) {
            assertThat(isPaid(application)).isTrue();

            network.leadTo(next.host(), next.port());
            redis.cli("REPLICAOF", "127.0.0.1", "1");

            waitUntil(() -> isPaid(application));
        }
    }

    @Test
    void whenRedisRestartsWithoutItsData_thenRunsStartAgainAndScriptsAreLoadedAgain() {
        try (TestApplication application = start()) {
            Browser user = application.newBrowser();
            user.post("/bookings");
            assertThat(user.post("/payments").statusCode()).isEqualTo(200);

            redis.cli("FLUSHALL");
            redis.cli("SCRIPT", "FLUSH");

            assertThat(user.post("/echo").body()).contains("FLOW_RUN_NOT_FOUND");
            for (String path : List.of("/bookings", "/payments", "/echo")) {
                assertThat(user.post(path).statusCode()).as(path).isEqualTo(200);
            }
        }
    }

    @Test
    void whenRedisIsDownAtTheStart_thenApplicationStartsAndUsesItLater(CapturedOutput output) {
        network.cut();
        try (TestApplication application = TestApplication.start(FLOWS, properties())) {
            assertThat(output)
                    .contains("The Redis of Guardian at redis://")
                    .contains("cannot be reached")
                    .contains("The application starts without it");
            Browser user = application.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.post("/payments").body()).contains("FLOW_UNAVAILABLE");

            network.repair();

            waitUntil(() -> isPaid(application));
        }
    }

    @Test
    void whenApplicationHasNoRedis_thenLogNamesTheFlowsAndTheProperties(CapturedOutput output) {
        try (TestApplication application = TestApplication.start(FLOWS)) {
            assertThat(output)
                    .contains(
                            "Guardian cannot protect [stage \"echo\" of flow \"Flow 1\" (ID 1), stage \"payments\" of flow")
                    .contains("Set guardian.redis.url, or guardian.redis.host");
            Browser user = application.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.post("/payments").statusCode()).isEqualTo(503);
            assertThat(user.post("/monitored-bookings").statusCode()).isEqualTo(200);
        }
    }

    private TestApplication start() {
        return start(ChangingHandler.class);
    }

    private TestApplication start(Class<?> configuration) {
        return TestApplication.startWithRedis(FLOWS, configuration, properties());
    }

    private String[] properties() {
        return new String[] {
            "guardian.redis.url=redis://127.0.0.1:" + network.port(), ENOUGH_ON_A_BUSY_COMPUTER, FEW_THREADS
        };
    }

    private static void waitUntil(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("time").isLessThan(end);
            try {
                Thread.sleep(50);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }
    }

    // Before Guardian. A server closes the connection when an interrupted thread writes to it, so the response waits.
    @Configuration(proxyBeanMethods = false)
    static class Interrupting {

        private static volatile boolean isActive;
        private static volatile boolean isStillInterrupted;

        @Bean
        FilterRegistrationBean<Filter> interruptingFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                if (!isActive) {
                    chain.doFilter(request, response);
                    return;
                }
                isActive = false;
                ContentCachingResponseWrapper held = new ContentCachingResponseWrapper((HttpServletResponse) response);
                Thread.currentThread().interrupt();
                try {
                    chain.doFilter(request, held);
                } finally {
                    isStillInterrupted = Thread.interrupted();
                }
                held.copyBodyToResponse();
            });
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    // Breaks something after Guardian has let the request pass.
    @RestController
    static class ChangingHandler {

        private static Runnable change = () -> {};

        @PostMapping({"/purchases", "/refunds", "/receipts"})
        String handle() {
            change.run();
            return "Done";
        }
    }
}
