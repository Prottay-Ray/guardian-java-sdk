package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Several instances of an application that share a real Redis. */
class RedisTest {

    private static final String KEY = TestApplication.randomKey();
    private static final int INSTANCES = 3;
    private static final int PARALLEL_REQUESTS = 60;
    private static final List<SampleFlow> FLOWS = List.of(
            // The payment moves the run to Redis.
            flow(1).sharingRequests()
                    .stage("bookings")
                    .stage("slow-payments", "storagePolicy", "SERVER")
                    .stage("echo")
                    .build(),
            // The run is in Redis from the beginning.
            flow(2).sharingRequests()
                    .stage("status", "storagePolicy", "SERVER", "responseValidator", "true")
                    .stage("slow-refunds", "storagePolicy", "SERVER")
                    .stage("echo")
                    .build(),
            // The run leaves Redis with the stage.
            flow(3).sharingRequests()
                    .stage("context-only-bookings", "storagePolicy", "SERVER")
                    .stage("slow-exports")
                    .stage("echo")
                    .build(),
            flow(4).stage("monitored-bookings")
                    .stage("monitored-payments")
                    .stage("writer")
                    .build(),
            flow(5).sharingRequests()
                    .stage("charges", "storagePolicy", "SERVER", "indexParams", "{'charge': [context.chargeId]}")
                    .stage(
                            "charge-webhooks",
                            "storagePolicy",
                            "SERVER",
                            "resolutionPolicy",
                            "IDENTIFIER_ONLY",
                            "lookupParams",
                            "{'charge': [request.query.id]}")
                    .stage("echo")
                    .build(),
            // Only the end of the run is in Redis. One of the two last stages can be done.
            flow(6).stage("carts")
                    .stage("slow-checkouts", "storagePolicy", "SERVER")
                    .separateStage("slow-cancellations", "storagePolicy", "SERVER")
                    .connect(1, 3)
                    .build());

    private static RedisServer redis;
    private static List<TestApplication> instances;

    @BeforeAll
    static void startInstances() {
        redis = RedisServer.start();
        instances = IntStream.range(0, INSTANCES)
                .mapToObj(number -> TestApplication.startWithRedis(
                        FLOWS,
                        SlowHandlers.class,
                        "guardian.keys.k1=" + KEY,
                        "guardian.redis.host=" + redis.host(),
                        "guardian.redis.port=" + redis.port(),
                        // This computer runs all instances and all clients at once.
                        "guardian.redis.timeout=2s"))
                .toList();
    }

    @AfterAll
    static void stopInstances() {
        instances.forEach(TestApplication::close);
        redis.close();
    }

    @Test
    void whenRunIsInRedis_thenEveryInstanceContinuesItWithTheValues() {
        Browser user = instances.get(0).newBrowser();
        assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
        Browser second = user.at(instances.get(1).newBrowser());
        assertThat(second.post("/slow-payments").body()).isEqualTo("Paid 42");
        assertThat(second.cookies()).hasSize(1);

        Browser third = second.at(instances.get(2).newBrowser());

        assertThat(third.post("/slow-payments").body()).contains("FLOW_VIOLATION");
        assertThat(third.post("/echo").statusCode()).isEqualTo(200);
        assertThat(third.cookies()).isEmpty();
        assertThat(second.post("/echo").body()).contains("FLOW_RUN_NOT_FOUND");
    }

    /** The proof for the promise of SERVER: whatever happens at the same time, the stage is done once. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "bookings slow-payments",
                "status?status=200&state=x slow-refunds",
                "context-only-bookings slow-exports",
                "carts slow-checkouts",
                "carts slow-checkouts slow-cancellations"
            })
    void whenManySendTheSameCookieToAllInstances_thenHandlerSucceedsExactlyOnce(String stages)
            throws InterruptedException, ExecutionException {
        String[] paths = stages.split(" ");
        String[] targets = Arrays.stream(paths).skip(1).map(path -> "/" + path).toArray(String[]::new);
        List<Browser> addresses =
                instances.stream().map(TestApplication::newBrowser).toList();
        ExecutorService users = Executors.newFixedThreadPool(PARALLEL_REQUESTS);
        try {
            for (int round = 0; round < 10; round++) {
                Browser user = instances.get(0).newBrowser();
                assertThat(user.post("/" + paths[0]).statusCode()).isEqualTo(200);
                SlowHandlers.SUCCESSES.set(0);
                List<HttpResponse<String>> responses = sendAll(users, user, addresses, targets);

                assertThat(SlowHandlers.SUCCESSES).hasValue(1);
                assertThat(responses)
                        .filteredOn(response -> response.statusCode() == 200)
                        .hasSize(1);
                for (String target : targets) {
                    assertThat(user.post(target).body()).as("an old cookie").contains("FLOW_");
                }
                assertThat(responses)
                        .filteredOn(response -> response.statusCode() != 200)
                        .allSatisfy(response -> assertThat(response.body())
                                .containsAnyOf(
                                        "FLOW_RUN_BUSY", "FLOW_RUN_OUTDATED", "FLOW_RUN_NOT_FOUND", "FLOW_VIOLATION"));
            }
        } finally {
            users.shutdownNow();
        }
    }

    private static List<HttpResponse<String>> sendAll(
            ExecutorService users, Browser user, List<Browser> addresses, String... paths)
            throws InterruptedException, ExecutionException {
        List<Callable<HttpResponse<String>>> requests = new ArrayList<>();
        for (int number = 0; number < PARALLEL_REQUESTS; number++) {
            Browser copy = user.at(addresses.get(number % INSTANCES));
            String path = paths[number / INSTANCES % paths.length];
            requests.add(() -> copy.post(path));
        }
        List<HttpResponse<String>> responses = new ArrayList<>();
        for (Future<HttpResponse<String>> response : users.invokeAll(requests)) {
            responses.add(response.get());
        }
        return responses;
    }

    @Test
    void whenWebhookComesManyTimesToAllInstances_thenItCountsOnceAndNobodyElseGetsTheRun()
            throws InterruptedException, ExecutionException {
        List<Browser> addresses =
                instances.stream().map(TestApplication::newBrowser).toList();
        ExecutorService callers = Executors.newFixedThreadPool(PARALLEL_REQUESTS);
        try {
            Browser user = instances.get(0).newBrowser();
            assertThat(user.post("/charges?id=ch-1").statusCode()).isEqualTo(200);
            Browser provider = instances.get(1).newBrowser();
            assertThat(provider.post("/charge-webhooks?id=ch-2").body()).contains("FLOW_RUN_NOT_FOUND");
            SlowHandlers.SUCCESSES.set(0);

            List<HttpResponse<String>> responses = sendAll(callers, provider, addresses, "/charge-webhooks?id=ch-1");

            assertThat(SlowHandlers.SUCCESSES).hasValue(1);
            assertThat(responses).allSatisfy(response -> {
                assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
                assertThat(response.statusCode() == 200 || response.body().contains("FLOW_RUN_NOT_FOUND"))
                        .isTrue();
            });
            assertThat(user.at(instances.get(2).newBrowser()).post("/echo").statusCode())
                    .isEqualTo(200);
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void whenTwoUsersHaveTheSameValue_thenWebhookFindsNeither() {
        assertThat(instances.get(0).newBrowser().post("/charges?id=same").statusCode())
                .isEqualTo(200);
        assertThat(instances.get(1).newBrowser().post("/charges?id=same").statusCode())
                .isEqualTo(200);

        assertThat(instances
                        .get(2)
                        .newBrowser()
                        .post("/charge-webhooks?id=same")
                        .body())
                .contains("FLOW_RUN_NOT_FOUND");
    }

    @Test
    void whenFlowOnlyUsesClientStorage_thenRedisReceivesNoCommand() {
        Browser user = instances.get(0).newBrowser();
        Map<String, Long> before = redis.commands();

        for (int round = 0; round < 20; round++) {
            assertThat(user.post("/monitored-bookings").statusCode()).isEqualTo(200);
            assertThat(user.post("/writer").body()).contains("FLOW_VIOLATION");
            assertThat(user.post("/monitored-payments").statusCode()).isEqualTo(200);
            assertThat(user.post("/writer").statusCode()).isEqualTo(200);
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.post("/stream").statusCode()).isEqualTo(200);
        }

        assertThat(redis.commands()).isEqualTo(before);
        // The number does change when Redis is used.
        user.post("/slow-payments");
        assertThat(redis.commands()).isNotEqualTo(before);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SlowController.class)
    static class SlowHandlers {

        static final AtomicInteger SUCCESSES = new AtomicInteger();
    }

    @RestController
    static class SlowController {

        private final FlowContext flowContext;

        SlowController(FlowContext flowContext) {
            this.flowContext = flowContext;
        }

        @PostMapping("/charges")
        void charge(@RequestParam String id) {
            flowContext.put("chargeId", id);
        }

        @PostMapping("/carts")
        void fill() {
            // Nothing to keep.
        }

        @PostMapping({
            "/slow-payments",
            "/slow-refunds",
            "/slow-exports",
            "/charge-webhooks",
            "/slow-checkouts",
            "/slow-cancellations"
        })
        String pay() throws InterruptedException {
            Thread.sleep(20);
            SlowHandlers.SUCCESSES.incrementAndGet();
            return "Paid " + flowContext.get("bookingId", Long.class).orElse(0L);
        }
    }
}
