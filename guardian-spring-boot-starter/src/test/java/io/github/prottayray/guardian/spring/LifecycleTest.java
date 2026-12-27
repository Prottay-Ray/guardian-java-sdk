package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Applications that stop, start again, share a process, or use virtual threads. */
class LifecycleTest {

    private static final String KEY = "guardian.keys.k1=" + TestApplication.randomKey();
    private static final List<SampleFlow> FLOWS = List.of(flow(1).stage("bookings", "storagePolicy", "SERVER")
            .stage("long-payments", "storagePolicy", "SERVER")
            .stage("echo")
            .build());
    // More than the 200 threads that Tomcat has without virtual ones.
    private static final int USERS = 250;

    // The shared pool can have too few threads on a small computer.
    private static final Executor OWN_THREAD = task -> new Thread(task).start();
    private static final CountDownLatch VISITOR_IS_THERE = new CountDownLatch(1);
    private static final CountDownLatch VISITOR_MAY_LEAVE = new CountDownLatch(1);

    private static CountDownLatch hasBegun = new CountDownLatch(1);
    private static CountDownLatch mayEnd = new CountDownLatch(1);
    private static RedisServer redis;

    @BeforeAll
    static void startRedis() {
        redis = RedisServer.start();
    }

    @AfterAll
    static void stopRedis() {
        redis.close();
    }

    @Test
    void whenApplicationStopsDuringRequest_thenRequestIsAnsweredAndCounts() throws InterruptedException {
        expectRequests(1);
        try (TestApplication other = start()) {
            TestApplication stopping = start("server.shutdown=graceful");
            Browser user = stopping.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            CompletableFuture<HttpResponse<String>> payment =
                    CompletableFuture.supplyAsync(() -> user.post("/long-payments"), OWN_THREAD);
            hasBegun.await();
            // Tomcat sends the end of a response after it counts the request as done. It can stop in between, and then
            // the response is lost, with or without Guardian. Another request keeps it running until the payment is
            // there.
            Browser visitor = stopping.newBrowser();
            CompletableFuture<Void> visit = CompletableFuture.runAsync(() -> visitor.post("/visits"), OWN_THREAD);
            VISITOR_IS_THERE.await();

            CompletableFuture<Void> stop = CompletableFuture.runAsync(stopping::close, OWN_THREAD);
            LockSupport.parkNanos(Duration.ofMillis(300).toNanos());
            assertThat(stop).isNotDone();
            mayEnd.countDown();

            assertThat(payment.join().statusCode()).isEqualTo(200);
            assertThat(stop).isNotDone();
            VISITOR_MAY_LEAVE.countDown();
            stop.join();
            // Its own response can be lost.
            visit.exceptionally(problem -> null).join();
            assertThat(user.at(other.newBrowser()).post("/long-payments").statusCode())
                    .isEqualTo(409);
        }
    }

    @Test
    void whenTwoApplicationsShareOneProcess_thenEachHasFlowsOfItsOwn() {
        try (TestApplication one = start()) {
            TestApplication two =
                    TestApplication.start(List.of(flow(2).stage("echo").build()));
            assertThat(one.newBrowser().post("/echo").statusCode()).isEqualTo(409);
            assertThat(two.newBrowser().post("/echo").statusCode()).isEqualTo(200);

            two.close();

            Browser user = one.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(one.newBrowser().post("/echo").statusCode()).isEqualTo(409);
        }
    }

    @Test
    void whenApplicationsStop_thenNoThreadOfGuardianStays() {
        Set<Thread> before = threadsOfGuardian();
        for (int number = 0; number < 3; number++) {
            try (TestApplication application = start()) {
                assertThat(application.newBrowser().post("/bookings").statusCode())
                        .isEqualTo(200);
                assertThat(threadsOfGuardian()).hasSizeGreaterThan(before.size());
            }
        }

        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!before.containsAll(threadsOfGuardian()) && System.nanoTime() < end) {
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        assertThat(before).containsAll(threadsOfGuardian());
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void whenThreadsAreVirtual_thenManyRequestsWaitAtTheSameTime() throws InterruptedException {
        expectRequests(USERS);
        try (TestApplication application = start("spring.threads.virtual.enabled=true")) {
            Browser first = application.newBrowser();
            List<Browser> users = Stream.generate(first::copy)
                    .limit(USERS)
                    .peek(user -> user.post("/bookings"))
                    .toList();
            List<Integer> statuses = new CopyOnWriteArrayList<>();
            List<Thread> payments = users.stream()
                    .map(user -> new Thread(
                            () -> statuses.add(user.post("/long-payments").statusCode())))
                    .toList();
            payments.forEach(Thread::start);
            hasBegun.await();
            mayEnd.countDown();
            for (Thread payment : payments) {
                payment.join();
            }

            assertThat(statuses).hasSize(USERS).containsOnly(200);
            assertThat(IntStream.range(0, USERS)
                            .map(number ->
                                    users.get(number).post("/long-payments").statusCode()))
                    .containsOnly(409);
        }
    }

    private static void expectRequests(int count) {
        hasBegun = new CountDownLatch(count);
        mayEnd = new CountDownLatch(1);
    }

    private static TestApplication start(String... properties) {
        return TestApplication.startWithRedis(
                FLOWS,
                LongHandler.class,
                Stream.concat(
                                Stream.of(
                                        KEY,
                                        "guardian.redis.host=" + redis.host(),
                                        "guardian.redis.port=" + redis.port(),
                                        "guardian.redis.timeout=5s"),
                                Stream.of(properties))
                        .toArray(String[]::new));
    }

    private static Set<Thread> threadsOfGuardian() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().matches("(guardian|lettuce).*"))
                .collect(Collectors.toSet());
    }

    @Configuration(proxyBeanMethods = false)
    @Import(LongHandler.Controller.class)
    static class LongHandler {

        @RestController
        static class Controller {

            @PostMapping("/long-payments")
            String pay() throws InterruptedException {
                hasBegun.countDown();
                mayEnd.await();
                return "done";
            }

            @PostMapping("/visits")
            void visit() throws InterruptedException {
                VISITOR_IS_THERE.countDown();
                VISITOR_MAY_LEAVE.await();
            }
        }
    }
}
