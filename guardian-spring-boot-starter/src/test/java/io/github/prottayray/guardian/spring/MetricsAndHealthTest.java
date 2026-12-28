package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.BrokenNetwork;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** What an operator sees of Guardian in the monitoring of the application. */
@ExtendWith(OutputCaptureExtension.class)
class MetricsAndHealthTest {

    private static final String REQUESTS = "guardian_requests_total";
    private static final String STAGES = "guardian_stages_total";
    private static final String OVERHEAD = "guardian_overhead_seconds_count";
    private static final String CALLS = "guardian_redis_calls_seconds_count";
    private static final String UP = "\"status\":\"UP\"";
    private static final String UNKNOWN = "\"status\":\"UNKNOWN\"";

    private static final List<SampleFlow> FLOWS = List.of(
            flow(1).stage("bookings")
                    .stage("payments", "requestValidator", "!has(request.body.id) || request.body.id == 1")
                    .stage("status")
                    .build(),
            flow(2).mode("MONITOR")
                    .stage("monitored-bookings")
                    .stage("monitored-payments")
                    .build(),
            flow(3).mode("CONTEXT_ONLY")
                    .stage("context-only-bookings")
                    .stage("context-only-payments")
                    .build());

    private static final List<SampleFlow> FLOWS_IN_REDIS = List.of(
            flow(1).stage("bookings", "storagePolicy", "SERVER")
                    .stage("payments")
                    .build(),
            flow(2).stage("cut", "storagePolicy", "SERVER").stage("echo").build());

    @Test
    void whenRequestsAreAllowedAndRefused_thenEachFlowAndStageIsCountedWithTheReason() {
        try (TestApplication application = TestApplication.start(FLOWS, Monitoring.PROPERTIES)) {
            Browser user = application.newBrowser();
            user.post("/payments");
            user.post("/bookings");
            user.post("/status?status=200&state=a");
            user.post("/payments", "{\"id\": 2}");
            user.post("/payments", "{\"id\": 1}");
            user.post("/monitored-payments");
            user.post("/context-only-bookings");

            Monitoring monitoring = new Monitoring(application);
            assertRequests(monitoring, "payments", "blocked", "no_run");
            assertRequests(monitoring, "payments", "blocked", "request_check");
            assertRequests(monitoring, "payments", "allowed", "none");
            assertRequests(monitoring, "status", "blocked", "order");
            assertRequests(monitoring, "monitored-payments", "would_block", "no_run");
            assertRequests(monitoring, "context-only-bookings", "not_checked", "none");
            assertThat(monitoring.metric(REQUESTS, "flow=\"Flow 2\"", "flow_id=\"2\""))
                    .isEqualTo(1);
        }
    }

    @Test
    void whenRunBrokeRuleBeforeEnforce_thenThisHasReasonOfItsOwn(CapturedOutput output) {
        FlowBuilder flow = flow(4).mode("MONITOR")
                .stage("bookings")
                .stage("payments", "requestValidator", "request.body.id == 1")
                .stage("status");
        try (TestApplication application = TestApplication.start(
                List.of(flow.build()), Monitoring.with("guardian.configuration.refresh-interval=1s"))) {
            Browser honest = application.newBrowser();
            honest.post("/bookings");
            honest.post("/payments", "{\"id\": 1}");
            Browser cheating = application.newBrowser();
            cheating.post("/bookings");
            cheating.post("/payments", "{\"id\": 2}");

            application.publish(List.of(flow.mode("ENFORCE").build()));

            Monitoring.waitUntil(
                    () -> application.newBrowser().post("/payments").statusCode() == 409);
            assertThat(cheating.post("/status?status=200&state=a").statusCode()).isEqualTo(409);
            assertThat(honest.post("/status?status=200&state=a").statusCode()).isEqualTo(200);
            assertRequests(new Monitoring(application), "status", "blocked", "before_enforce");
            assertThat(output)
                    .contains("Flow \"Flow 4\" (ID 4) blocked a request for stage \"status\" of version 4: before the"
                            + " flow was enforced, its run broke a rule in MONITOR");
        }
    }

    /** The traffic of each version, and nothing of versions that no run can have any more. */
    @Test
    void whenNewVersionIsPublished_thenTrafficIsCountedForEachVersionUntilItIsGone() {
        SampleFlow oldAlone = bookingFlow().version(10, 10).build();
        SampleFlow old = bookingFlow().version(10, 11).build();
        SampleFlow current = bookingFlow().version(11, 11).build();
        try (TestApplication application = TestApplication.start(
                List.of(oldAlone), Monitoring.with("guardian.configuration.refresh-interval=1s"))) {
            Monitoring monitoring = new Monitoring(application);
            Browser before = application.newBrowser();
            before.post("/bookings");

            application.publish(List.of(old, current));
            Monitoring.waitUntil(() -> {
                application.newBrowser().post("/payments");
                return versionMetric(monitoring, REQUESTS, 11, "payments", "blocked") != null;
            });
            before.post("/payments");
            application.newBrowser().post("/bookings");

            assertThat(versionMetric(monitoring, REQUESTS, 10, "payments", "allowed"))
                    .isEqualTo(1);
            assertThat(versionMetric(monitoring, STAGES, 10, "payments", "done"))
                    .isEqualTo(1);

            application.publish(List.of(current));

            Monitoring.waitUntil(
                    () -> monitoring.metrics().stream().noneMatch(line -> line.contains("version=\"10\"")));
            assertThat(versionMetric(monitoring, REQUESTS, 11, "bookings", "allowed"))
                    .isEqualTo(1);
            assertThat(versionMetric(monitoring, STAGES, 11, "bookings", "done"))
                    .isEqualTo(1);
        }
    }

    private static FlowBuilder bookingFlow() {
        return flow(1).stage("bookings").stage("payments");
    }

    private static Double versionMetric(Monitoring monitoring, String name, int version, String stage, String result) {
        return monitoring.metric(
                name, "version=\"" + version + "\"", "stage=\"" + stage + "\"", "result=\"" + result + "\"");
    }

    /** Somebody who replaces the key compares these lines of all instances after each step. */
    @Test
    void whenKeyIsReplaced_thenMetricShowsWhichKeysAreAcceptedAndWhichIsActive(CapturedOutput output) {
        try (TestApplication application = TestApplication.start(
                FLOWS,
                Monitoring.with("guardian.keys.k2=" + TestApplication.randomKey(), "guardian.active-key-id=k1"))) {
            Monitoring monitoring = new Monitoring(application);

            assertThat(monitoring.metric("guardian_keys", "key_id=\"k1\"", "active=\"true\""))
                    .isEqualTo(1);
            assertThat(monitoring.metric("guardian_keys", "key_id=\"k2\"", "active=\"false\""))
                    .isEqualTo(1);
            assertThat(monitoring.metrics())
                    .filteredOn(line -> line.startsWith("guardian_keys{"))
                    .hasSize(2)
                    .allSatisfy(line -> {
                        Matcher fingerprint =
                                Pattern.compile("fingerprint=\"([^\"]{8})\"").matcher(line);
                        assertThat(fingerprint.find()).isTrue();
                        assertThat(output).contains("=" + fingerprint.group(1));
                    });
        }
    }

    private static void assertRequests(Monitoring monitoring, String stage, String result, String reason) {
        assertThat(monitoring.metric(
                        REQUESTS, "stage=\"" + stage + "\"", "result=\"" + result + "\"", "reason=\"" + reason + "\""))
                .as(stage + " " + result + " " + reason)
                .isEqualTo(1);
    }

    @Test
    void whenStagesAreHandled_thenResultAndOverheadAreMeasured() {
        try (TestApplication application = TestApplication.start(FLOWS, Monitoring.PROPERTIES)) {
            Browser user = application.newBrowser();
            user.post("/bookings");
            user.post("/payments");
            user.post("/status?status=500&state=a");
            user.post("/bookings");
            user.post("/status?status=200&state=a");
            user.post("/echo");

            Monitoring monitoring = new Monitoring(application);
            assertThat(monitoring.metric(STAGES, "stage=\"bookings\"", "result=\"done\""))
                    .isEqualTo(2);
            assertThat(monitoring.metric(STAGES, "stage=\"status\"", "result=\"not_done\""))
                    .isEqualTo(1);
            // The requests for the metrics belong to no flow either.
            assertThat(monitoring.metric(OVERHEAD, "step=\"match\"")).isGreaterThan(1);
            assertThat(monitoring.metric(OVERHEAD, "step=\"check\"")).isEqualTo(5);
            assertThat(monitoring.metric(OVERHEAD, "step=\"save\"")).isEqualTo(4);
            assertThat(monitoring.metrics()).noneMatch(line -> line.startsWith("guardian_redis_available"));
        }
    }

    @Test
    void whenHandlerIsSlow_thenItsTimeIsNotOverhead() {
        List<SampleFlow> flows = List.of(flow(1).stage("slow").stage("end").build());
        try (TestApplication application = TestApplication.start(flows, SlowHandler.class, Monitoring.PROPERTIES)) {
            Monitoring monitoring = new Monitoring(application);

            application.newBrowser().post("/slow");

            assertThat(monitoring.metric("guardian_overhead_seconds_sum", "step=\"check\"")
                            + monitoring.metric("guardian_overhead_seconds_sum", "step=\"save\""))
                    .isPositive()
                    .isLessThan(SlowHandler.SECONDS);
        }
    }

    @Test
    void whenGuardianServerStops_thenAgeAndFailuresGrowAndHealthNeverSaysDown() {
        try (TestApplication application =
                TestApplication.start(FLOWS, Monitoring.with("guardian.configuration.refresh-interval=1s"))) {
            Monitoring monitoring = new Monitoring(application);
            String refreshes = "guardian_configuration_refreshes_total";
            assertThat(monitoring.metric(refreshes, "result=\"succeeded\"")).isPositive();
            assertThat(monitoring.get("health/guardian").body())
                    .contains(UP, "\"configuration\":\"LOADED\"", "\"environment\":\"Development\"", "\"flows\":3");

            application.stopServer();

            Monitoring.waitUntil(() -> monitoring.metric(refreshes, "result=\"failed\"", "reason=\"unreachable\"") > 1);
            Monitoring.waitUntil(() -> monitoring.metric("guardian_configuration_age_seconds") > 2);
            assertThat(monitoring.metric("guardian_configuration_age_seconds")).isLessThan(60);
            assertThat(monitoring.get("health/guardian").statusCode()).isEqualTo(200);
            assertThat(monitoring.get("health/guardian").body())
                    .contains(UNKNOWN, "\"refreshFailed\":\"UNREACHABLE\"")
                    .doesNotContain("127.0.0.1");
            assertApplicationStaysInService(monitoring);
        }
    }

    @Test
    void whenCredentialIsRefusedAtStartup_thenSavedFlowsProtectAndMonitoringShowsIt(@TempDir Path directory) {
        String key = "guardian.keys.k1=" + TestApplication.randomKey();
        String file = "guardian.configuration.file=" + directory.resolve("guardian.json");
        TestApplication.start(FLOWS, key, file).close();

        try (TestApplication application = TestApplication.start(
                FLOWS, Monitoring.with(key, file, "guardian.credential-secret=" + "A".repeat(43)))) {
            assertThat(application.newBrowser().post("/payments").statusCode()).isEqualTo(409);
            Monitoring monitoring = new Monitoring(application);
            assertThat(monitoring.get("health/guardian").body())
                    .contains(UNKNOWN, "\"configuration\":\"LOADED\"", "\"refreshFailed\":\"REJECTED\"");
            assertThat(monitoring.metric(
                            "guardian_configuration_refreshes_total", "result=\"failed\"", "reason=\"rejected\""))
                    .isPositive();
            assertThat(monitoring.metric("guardian_configuration_age_seconds")).isFinite();
            assertApplicationStaysInService(monitoring);
        }
    }

    @Test
    void whenThereIsNoConfiguration_thenItsAgeIsInfiniteAndHealthSaysSo() {
        try (TestApplication application = TestApplication.start(
                FLOWS,
                Monitoring.with(
                        "guardian.server-url=http://127.0.0.1:1",
                        "guardian.configuration.startup-timeout=0s",
                        "guardian.configuration.required=false"))) {
            Monitoring monitoring = new Monitoring(application);

            assertThat(monitoring.metric("guardian_configuration_age_seconds")).isInfinite();
            assertThat(monitoring.get("health/guardian").body()).contains(UNKNOWN, "\"configuration\":\"MISSING\"");
            assertApplicationStaysInService(monitoring);
        }
    }

    @Test
    void whenVersionCannotBeUsed_thenMetricAndHealthSayWhatItMeans() {
        List<SampleFlow> flows = List.of(
                unusable(flow(1).version(12, 12).stage("bookings").stage("payments")),
                flow(1).version(11, 12).stage("bookings").stage("payments").build(),
                unusable(flow(2).version(20, 20).stage("status")),
                flow(3).version(30, 30)
                        .mode("MONITOR")
                        .stage("monitored-bookings", "requestMatcher", "nonsense(")
                        .build(),
                unusable(flow(4).version(40, 40).mode("CONTEXT_ONLY").stage("context-only-bookings")));
        try (TestApplication application = TestApplication.start(flows, Monitoring.PROPERTIES)) {
            Monitoring monitoring = new Monitoring(application);

            requireEffect(monitoring, 1, "enforce", "older_version");
            requireEffect(monitoring, 2, "enforce", "unavailable");
            requireEffect(monitoring, 3, "monitor", "unprotected");
            requireEffect(monitoring, 4, "context_only", "unavailable");
            assertThat(monitoring.get("health/guardian").body())
                    .contains(
                            UNKNOWN,
                            "version 12 of flow \\\"Flow 1\\\" (ID 1): OLDER_VERSION",
                            "version 20 of flow \\\"Flow 2\\\" (ID 2): UNAVAILABLE",
                            "version 30 of flow \\\"Flow 3\\\" (ID 3): UNPROTECTED");
        }
    }

    @Test
    void whenVersionThatWaitsCannotBeUsed_thenMetricAndHealthSaySoAndRequestsPass() {
        List<SampleFlow> flows = List.of(
                unusable(flow(1).version(11, 10).waiting(11).stage("bookings").stage("payments")),
                flow(1).version(10, 10).waiting(11).stage("bookings").build(),
                unusable(flow(2).version(20, 20).notStarted().stage("monitored-bookings")));
        try (TestApplication application = TestApplication.start(flows, Monitoring.PROPERTIES)) {
            Monitoring monitoring = new Monitoring(application);
            Browser user = application.newBrowser();

            requireEffect(monitoring, 1, "enforce", "waiting");
            requireEffect(monitoring, 2, "enforce", "waiting");
            assertThat(monitoring.get("health/guardian").body())
                    .contains("version 11 of flow \\\"Flow 1\\\" (ID 1): WAITING");
            for (String path : List.of("/bookings", "/payments", "/monitored-bookings")) {
                assertThat(user.post(path).statusCode()).as(path).isEqualTo(200);
            }
        }
    }

    @Test
    void whenNoVersionCanBeUsed_thenOnlyEnforcedFlowRefusesRequests() {
        List<SampleFlow> flows = List.of(
                unusable(flow(2).stage("status")),
                unusable(flow(3).mode("MONITOR").stage("monitored-bookings")));
        try (TestApplication application = TestApplication.start(flows, Monitoring.PROPERTIES)) {
            Monitoring monitoring = new Monitoring(application);
            Browser user = application.newBrowser();
            HttpResponse<String> refused = user.post("/status");
            assertThat(refused.statusCode()).isEqualTo(503);
            assertThat(refused.body()).contains("FLOW_UNAVAILABLE");
            assertThat(user.post("/monitored-bookings").statusCode()).isEqualTo(200);
            assertThat(monitoring.metric(
                            REQUESTS,
                            "flow=\"Flow 2\"",
                            "version=\"unknown\"",
                            "stage=\"status\"",
                            "reason=\"unavailable\"",
                            "result=\"blocked\""))
                    .isEqualTo(1);
        }
    }

    @Test
    void whenSettingCannotBeRead_thenMetricAndHealthNameTheFlow() {
        List<SampleFlow> flows = List.of(
                flow(1).stage("bookings").build(),
                flow(2).mode("STRICT").stage("status").build());
        try (TestApplication application = TestApplication.start(flows, Monitoring.PROPERTIES)) {
            Monitoring monitoring = new Monitoring(application);

            assertThat(monitoring.metric("guardian_unreadable_settings", "flow=\"Flow 2\"", "effect=\"unprotected\""))
                    .isEqualTo(1);
            assertThat(monitoring.get("health/guardian").body())
                    .contains(UNKNOWN, "flow \\\"Flow 2\\\" (ID 2): UNPROTECTED");
        }
    }

    private static SampleFlow unusable(FlowBuilder flow) {
        return flow.build().with("requires", "[\"SOMETHING_NEW\"]");
    }

    private static void requireEffect(Monitoring monitoring, long flow, String mode, String effect) {
        assertThat(monitoring.metric(
                        "guardian_unusable_versions",
                        "flow=\"Flow " + flow + "\"",
                        "mode=\"" + mode + "\"",
                        "effect=\"" + effect + "\""))
                .isEqualTo(1);
    }

    @Test
    void whenFlowNeedsRedisThatIsNotConfigured_thenHealthNamesTheFlow() {
        List<SampleFlow> flows = List.of(flow(1).stage("bookings", "storagePolicy", "SERVER")
                .stage("payments")
                .build());
        try (TestApplication application = TestApplication.start(flows, Monitoring.PROPERTIES)) {
            assertThat(new Monitoring(application).get("health/guardian").body())
                    .contains(UNKNOWN, "\"redis\":\"NOT_CONFIGURED\"", "\"flowsWithoutRedis\":[");
        }
    }

    @Test
    void whenRedisStopsAndComesBack_thenMetricsAndHealthFollow() throws IOException {
        try (RedisServer redis = RedisServer.start();
                BrokenNetwork network = new BrokenNetwork(redis.host(), redis.port());
                TestApplication application = TestApplication.startWithRedis(
                        FLOWS_IN_REDIS, CutWhileHandling.class, withRedis("redis://127.0.0.1:" + network.port()))) {
            Monitoring monitoring = new Monitoring(application);
            application.newBrowser().post("/bookings");
            assertThat(monitoring.metric(CALLS, "result=\"succeeded\"")).isPositive();
            assertRedis(monitoring, "AVAILABLE", 1, 0);
            assertThat(monitoring.get("health/guardian").body()).contains(UP);

            CutWhileHandling.cut = network::cut;
            assertThat(application.newBrowser().post("/cut").statusCode()).isEqualTo(200);
            for (int i = 0; i < 5; i++) {
                application.newBrowser().post("/bookings");
            }

            assertThat(monitoring.metric(STAGES, "stage=\"cut\"", "result=\"not_saved\""))
                    .isEqualTo(1);
            assertThat(monitoring.metric(CALLS, "result=\"failed\"")).isPositive();
            assertThat(monitoring.metric(REQUESTS, "stage=\"bookings\"", "reason=\"unavailable\""))
                    .isEqualTo(5);
            assertRedis(monitoring, "PAUSED", 0, 1);
            assertApplicationStaysInService(monitoring);

            network.repair();
            Monitoring.waitUntil(
                    () -> application.newBrowser().post("/bookings").statusCode() == 200);
            assertRedis(monitoring, "AVAILABLE", 1, 0);
        }
    }

    @Test
    void whenRedisWasNeverThere_thenHealthSaysSoWithoutTheAddress() {
        try (TestApplication application = TestApplication.start(
                FLOWS_IN_REDIS, CutWhileHandling.class, withRedis("redis://:secret-password@127.0.0.1:1"))) {
            Monitoring monitoring = new Monitoring(application);

            assertRedis(monitoring, "DISCONNECTED", 0, 0);
            assertThat(monitoring.get("health").body())
                    .contains(UNKNOWN)
                    .doesNotContain("secret-password", "127.0.0.1");
            assertApplicationStaysInService(monitoring);
        }
    }

    private static String[] withRedis(String url) {
        return Monitoring.with("guardian.redis.url=" + url, "guardian.redis.timeout=2s");
    }

    private static void assertRedis(Monitoring monitoring, String state, double available, double paused) {
        assertThat(monitoring.metric("guardian_redis_available")).isEqualTo(available);
        assertThat(monitoring.metric("guardian_redis_paused")).isEqualTo(paused);
        assertThat(monitoring.get("health/guardian").body()).contains("\"redis\":\"" + state + "\"");
    }

    private static void assertApplicationStaysInService(Monitoring monitoring) {
        for (String endpoint : List.of("health", "health/readiness", "health/liveness")) {
            assertThat(monitoring.get(endpoint).statusCode()).as(endpoint).isEqualTo(200);
            assertThat(monitoring.get(endpoint).body()).as(endpoint).startsWith("{");
        }
    }

    /** Takes its time. */
    @RestController
    static class SlowHandler {

        private static final double SECONDS = 1;

        @PostMapping("/slow")
        String handle() throws InterruptedException {
            Thread.sleep(1_000);
            return "Done";
        }
    }

    /** Loses the connection to Redis after Guardian has let the request pass. */
    @RestController
    static class CutWhileHandling {

        private static Runnable cut = () -> {};

        @PostMapping("/cut")
        String handle() {
            cut.run();
            return "Done";
        }
    }
}
