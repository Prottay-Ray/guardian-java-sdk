package io.github.prottayray.guardian.spring.test.internal;

import static io.github.prottayray.guardian.spring.test.internal.ExampleFlows.list;
import static io.github.prottayray.guardian.spring.test.internal.ExampleFlows.map;
import static io.github.prottayray.guardian.spring.test.internal.ExampleFlows.nameOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.spring.test.TestUser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

/**
 * Sends the requests of {@code flow-examples.json} as a test user, with flows from files. A run in memory and a run in a
 * real Redis have to give the same results.
 */
class FlowExamplesTest {

    private static final ExampleFlows FILE = new ExampleFlows();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final int BLOCKED = 409;
    // guardian-server does not publish these flows. The SDK only has to do something sensible with them.
    private static final List<String> REFUSED_FILES = List.of(
            "a first stage with a way back continues the run, and starts again when it may not continue",
            "a stage cannot repeat without a connector to itself",
            "only the values of the last stage find a run");

    // Here the client sends a cookie that a browser has already thrown away.
    private static final String LONGER_THAN_BROWSER = "a run is accepted until 5 seconds after its end";

    private static List<String> files;
    private static ExampleApplication inMemory;
    private static ExampleApplication withRedis;
    private static RealRedis redis;

    @BeforeAll
    static void startApplications(@TempDir Path directory) {
        files = FILE.write(directory);
        List<String> usable = IntStream.rangeClosed(1, files.size())
                .filter(FlowExamplesTest::isUsable)
                .mapToObj(number -> files.get(number - 1))
                .toList();
        redis = new RealRedis();
        // The time stands still, because some examples are exactly at a limit.
        inMemory = new ExampleApplication(
                usable, "booking-service", InstantSource.fixed(Instant.now().truncatedTo(ChronoUnit.MILLIS)), null);
        withRedis = new ExampleApplication(usable, "booking-service", InstantSource.system(), redis);
    }

    @AfterAll
    static void stopApplications() {
        inMemory.close();
        withRedis.close();
        redis.close();
    }

    @TestFactory
    Stream<DynamicTest> whenRedisIsInMemory_thenOutcomesAreThoseOfTheFile() {
        return IntStream.rangeClosed(1, FILE.cases().size())
                .filter(FlowExamplesTest::isUsable)
                .mapToObj(number -> DynamicTest.dynamicTest(titleOf(number), () -> walk(inMemory, number)));
    }

    @TestFactory
    Stream<DynamicTest> whenRedisIsReal_thenOutcomesAreThoseOfTheFile() {
        return IntStream.rangeClosed(1, FILE.cases().size())
                .filter(FlowExamplesTest::isUsable)
                .filter(FlowExamplesTest::usesRedis)
                .mapToObj(number -> DynamicTest.dynamicTest(titleOf(number), () -> {
                    redis.clear();
                    redis.countScripts();
                    walk(withRedis, number);
                    assertThat(redis.countScripts()).as("scripts in Redis").isPositive();
                }));
    }

    @TestFactory
    Stream<DynamicTest> whenServerWouldRefuseFlow_thenFileIsRefusedToo() {
        return REFUSED_FILES.stream()
                .map(title -> DynamicTest.dynamicTest(title, () -> {
                    int number = 1
                            + FILE.cases().stream()
                                    .map(example -> example.get("name"))
                                    .toList()
                                    .indexOf(title);
                    assertThatThrownBy(() -> new FlowFiles(
                                    List.of(files.get(number - 1)), new DefaultResourceLoader(), "booking-service"))
                            .hasMessageContaining("cannot be used");
                }));
    }

    private static boolean isUsable(int number) {
        return !REFUSED_FILES.contains(titleOf(number)) && !LONGER_THAN_BROWSER.equals(titleOf(number));
    }

    private static String titleOf(int number) {
        return (String) FILE.cases().get(number - 1).get("name");
    }

    /** Everything else has nothing to do with Redis. */
    private static boolean usesRedis(int number) {
        return list(map(FILE.cases().get(number - 1).get("flow")).get("stages")).stream()
                .anyMatch(stage -> "SERVER".equals(stage.get("storagePolicy")));
    }

    private static void walk(ExampleApplication application, int number) {
        Map<String, Object> example = FILE.cases().get(number - 1);
        TestUser user = application.users().newUser().in(nameOf(number));
        application.flowId = application.users().flows().choose(nameOf(number)).id();
        if (example.containsKey("startAfter")) {
            Map<String, Object> start = map(example.get("startAfter"));
            user.after((String) start.get("stageKey"), map(start.get("context")));
        }
        int step = 0;
        for (Map<String, Object> given : list(example.get("steps"))) {
            step++;
            Map<String, Object> all = FILE.withDefaults("step", given);
            user.letTimePass(Duration.ofMillis((Long) all.get("afterMs")));
            Map<String, Object> expected = FILE.withDefaults("expected", all.get("expected"));
            Map<String, Object> actual = send(application, user, all);
            if (expected.containsKey("runAfter")) {
                actual.put("runAfter", runOf(application, (SimulatedUser) user, number));
            }
            assertThat(actual).as("step " + step).isEqualTo(expected);
        }
    }

    private static Map<String, Object> send(ExampleApplication application, TestUser user, Map<String, Object> step) {
        application.response = map(step.get("response"));
        application.stores = map(step.get("stores"));
        application.outcome.clear();
        application.outcome.putAll(FILE.withDefaults("expected", Map.of("outcome", "NO_STAGE")));
        Map<String, Object> request = FILE.withDefaults("request", step.get("request"));
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(application.url() + request.get("target")))
                .method((String) request.get("method"), HttpRequest.BodyPublishers.ofString((String)
                        request.get("body")));
        list(request.get("headers"))
                .forEach(header -> builder.header((String) header.get("name"), (String) header.get("value")));
        // Time only passes for the runs of a user, so the first request has to be one of theirs.
        boolean hasNoRun = ((SimulatedUser) user).jar().current().isEmpty();
        if (hasNoRun || Boolean.TRUE.equals(step.get("sendsCookie"))) {
            builder.header("Cookie", user.cookieHeader());
        }
        HttpResponse<String> answer = send(builder.build());
        Map<String, Object> outcome = new LinkedHashMap<>(application.outcome);
        if (answer.statusCode() == BLOCKED) {
            outcome.put("blockedReason", answer.body().replaceFirst("(?s).*\"code\":\"(\\w+)\".*", "$1"));
        }
        return outcome;
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException exception) {
            throw new AssertionError(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private static Map<String, Object> runOf(ExampleApplication application, SimulatedUser user, int number) {
        Flow flow = application.users().flows().choose(nameOf(number));
        Run run = application.users().runs().find(flow, user.jar().current());
        if (run == null) {
            return null;
        }
        // With a real Redis, a little time passes while the test runs.
        long left = Duration.between(application.now(), run.endsAt())
                .plusMillis(900)
                .toSeconds();
        return Map.of(
                "stageKey",
                application
                        .users()
                        .flows()
                        .version(flow)
                        .stage(run.stageKey())
                        .orElseThrow()
                        .name(),
                "stageCount",
                run.stageCount(),
                "storagePolicy",
                run.isServerSide() ? "SERVER" : "CLIENT",
                "expiresAfterMs",
                Duration.ofSeconds(left).toMillis(),
                "context",
                run.context());
    }
}
