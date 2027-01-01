package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

// What guardian.enabled=false stops in an application, and what it means for the other services of a flow.
@ExtendWith(OutputCaptureExtension.class)
class SwitchedOffTest {

    private static final String WARNING = "Guardian is switched off by the property guardian.enabled.";
    private static final String OFF = "guardian.enabled=false";
    private static final String KEY = "guardian.keys.k1=" + TestApplication.randomKey();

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
    void whenGuardianIsSwitchedOff_thenNothingOfItRuns(CapturedOutput output) {
        Set<Thread> threads = threadsOfGuardian();
        long connections = connectionsToRedis();
        try (TestApplication switchedOff = TestApplication.start(flowWithStorage("SERVER"), withRedis(OFF))) {
            assertThat(switchedOff.newBrowser().post("/bookings").statusCode()).isEqualTo(200);

            assertThat(switchedOff.requestsToServer()).isEmpty();
            assertThat(connectionsToRedis())
                    .as("only the one that asks for the number")
                    .isEqualTo(connections + 1);
            assertThat(threads).containsAll(threadsOfGuardian());
            Monitoring monitoring = new Monitoring(switchedOff);
            assertThat(monitoring.get("prometheus").statusCode()).isEqualTo(200);
            assertThat(monitoring.metrics()).isEmpty();
            assertThat(monitoring.get("health").body())
                    .contains("\"status\":\"UP\"")
                    .doesNotContain("\"guardian\"");
            assertThat(output).containsOnlyOnce(WARNING);
        }
    }

    @Test
    void whenGuardianIsSwitchedOff_thenRequestsPassAndCookiesStayAsTheyAre(CapturedOutput output) {
        List<SampleFlow> flows = flowWithStorage("SERVER");
        try (TestApplication enforcing = TestApplication.startWithRedis(flows, withRedis())) {
            Browser user = enforcing.newBrowser();
            assertThat(user.post("/payments").statusCode()).isEqualTo(409);
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.cookies()).isNotEmpty();
            assertThat(output).doesNotContain(WARNING);

            try (TestApplication switchedOff = TestApplication.start(flows, withRedis(OFF))) {
                assertThat(switchedOff.newBrowser().post("/payments").statusCode())
                        .isEqualTo(200);
                Browser sameUser = user.at(switchedOff.newBrowser());
                HttpResponse<String> payment = sameUser.post("/payments");
                HttpResponse<String> booking = sameUser.post("/bookings");

                assertThat(payment.body()).contains("\"paid\":0", "\"flows\":[]");
                assertThat(payment.headers().allValues("Set-Cookie")).isEmpty();
                assertThat(booking.headers().allValues("Set-Cookie")).isEmpty();
            }
        }
    }

    @Test
    void whenAllOtherPropertiesAreWrong_thenApplicationStillStartsWithoutGuardian(CapturedOutput output) {
        try (TestApplication switchedOff = TestApplication.start(
                flowWithStorage("CLIENT"),
                OFF,
                "spring.main.lazy-initialization=true",
                "guardian.server-url=not a url",
                "guardian.credential-id=",
                "guardian.credential-secret=${MISSING_VARIABLE}",
                "guardian.keys.k1=not a key",
                "guardian.active-key-id=k2",
                "guardian.monitored-flows=all",
                "guardian.run.owner=nobody",
                "guardian.cookie.max-total-size=large",
                "guardian.configuration.refresh-interval=never",
                "guardian.redis.url=not a url",
                "guardian.redis.host=redis")) {
            assertThat(switchedOff.newBrowser().post("/payments").statusCode()).isEqualTo(200);
            assertThat(output).containsOnlyOnce(WARNING);
        }
    }

    // Both services have all handlers here. A user does each stage in the service that is named.
    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenOneServiceIsSwitchedOff_thenTheOthersBlockItsUsers(String storage) {
        List<SampleFlow> flows = flowWithStorage(storage);
        try (TestApplication enforcing = TestApplication.startWithRedis(flows, withRedis());
                TestApplication switchedOff = TestApplication.start(flows, withRedis(OFF))) {
            Browser beginner = switchedOff.newBrowser();
            assertThat(beginner.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(beginner.at(enforcing.newBrowser()).post("/payments").body())
                    .as("the first stage was in the service that is switched off")
                    .contains("FLOW_RUN_NOT_FOUND");

            Browser user = enforcing.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            Browser elsewhere = user.at(switchedOff.newBrowser());
            assertThat(elsewhere.post("/payments").statusCode()).isEqualTo(200);
            assertThat(elsewhere.post("/payments").statusCode())
                    .as("nobody counts the stage")
                    .isEqualTo(200);
            assertThat(user.post("/echo").body())
                    .as("the stage before was in the service that is switched off")
                    .contains("FLOW_VIOLATION");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenFlowIsMonitored_thenOneSwitchedOffServiceBlocksNobody(String storage) {
        List<SampleFlow> flows = List.of(stages(storage).mode("MONITOR").build());
        try (TestApplication monitoring = TestApplication.startWithRedis(flows, withRedis());
                TestApplication switchedOff = TestApplication.start(flows, withRedis(OFF))) {
            Browser user = monitoring.newBrowser();
            assertThat(user.post("/bookings").statusCode()).isEqualTo(200);
            assertThat(user.at(switchedOff.newBrowser()).post("/payments").statusCode())
                    .isEqualTo(200);
            assertThat(user.post("/echo").statusCode()).isEqualTo(200);
        }
    }

    private static List<SampleFlow> flowWithStorage(String storage) {
        return List.of(stages(storage).build());
    }

    private static FlowBuilder stages(String storage) {
        return flow(1).stage("bookings", "storagePolicy", storage)
                .stage("payments", "storagePolicy", storage)
                .stage("echo");
    }

    private static String[] withRedis(String... more) {
        return Stream.of(
                        Arrays.stream(Monitoring.PROPERTIES),
                        Stream.of(
                                KEY,
                                "guardian.redis.host=" + redis.host(),
                                "guardian.redis.port=" + redis.port(),
                                "guardian.redis.timeout=2s"),
                        Arrays.stream(more))
                .flatMap(all -> all)
                .toArray(String[]::new);
    }

    private static long connectionsToRedis() {
        return redis.cli("INFO", "stats").stream()
                .filter(line -> line.startsWith("total_connections_received:"))
                .mapToLong(line -> Long.parseLong(line.split(":")[1].trim()))
                .findFirst()
                .orElseThrow();
    }

    private static Set<Thread> threadsOfGuardian() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().matches("(guardian|lettuce).*"))
                .collect(Collectors.toSet());
    }
}
