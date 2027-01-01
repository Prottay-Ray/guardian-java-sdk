package io.github.prottayray.guardian.core.internal.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

// sharing-examples.json says when flows leave a request to each other.
class SharingExamplesTest {

    @TestFactory
    Stream<DynamicTest> whenRequestBelongsToSeveralFlows_thenOutcomeIsThatOfTheFile() throws Exception {
        return list(read().get("cases")).stream()
                .map(example -> DynamicTest.dynamicTest((String) example.get("name"), () -> walk(example)));
    }

    private static Map<String, Object> read() throws IOException, JsonException {
        try (InputStream file = SharingExamplesTest.class.getResourceAsStream("/sharing-examples.json")) {
            return map(JsonReader.read(file.readAllBytes()));
        }
    }

    private static void walk(Map<String, Object> example) {
        Map<String, Map<String, Object>> flows = new LinkedHashMap<>();
        list(example.get("flows")).forEach(flow -> flows.put(flow.get("id").toString(), new LinkedHashMap<>(flow)));
        World world = new World(buildAll(flows));
        FlowGuard instance = world.newInstance();
        Map<String, String> browser = Map.of();
        int number = 0;
        for (Map<String, Object> step : list(example.get("steps"))) {
            number++;
            world.waitFor(Duration.ofMillis((Long) step.getOrDefault("afterMs", 0L)));
            map(step.getOrDefault("changes", Map.of()))
                    .forEach((id, changes) -> flows.get(id).putAll(map(changes)));
            world.publish(buildAll(flows));
            world.refused.clear();

            boolean sendsCookies = Boolean.TRUE.equals(step.getOrDefault("sendsCookies", true));
            GuardedRequest request = send(instance, step, sendsCookies ? browser : Map.of());

            assertThat(reasonOf(request)).as("step " + number).isEqualTo(step.get("blockedReason"));
            assertThat(world.refused)
                    .as("step " + number)
                    .extracting(result -> result.flow().id())
                    .isEqualTo(step.get("reported"));
            if (request.blockedWith().isEmpty()) {
                map(step.getOrDefault("stores", Map.of())).forEach(request.context()::put);
                Map<String, String> after = World.succeed(request, sendsCookies ? browser : Map.of());
                browser = sendsCookies ? after : browser;
            }
        }
    }

    private static GuardedRequest send(FlowGuard instance, Map<String, Object> step, Map<String, String> cookies) {
        return instance.check(new IncomingRequest(
                        Map.of(
                                "method",
                                "POST",
                                "path",
                                "/" + step.get("stage"),
                                "body",
                                step.getOrDefault("body", Map.of())),
                        new RequestCookies(cookies, 0),
                        Caller.notAsked()))
                .orElseThrow();
    }

    private static Object reasonOf(GuardedRequest request) {
        Verdict verdict = request.blockedWith().orElse(null);
        return verdict == null
                ? null
                : switch (verdict) {
                    case RUN_NOT_FOUND, LOOKUP_REFUSED -> "FLOW_RUN_NOT_FOUND";
                    default -> "FLOW_" + verdict;
                };
    }

    private static FlowBuilder[] buildAll(Map<String, Map<String, Object>> flows) {
        return flows.values().stream().map(SharingExamplesTest::build).toArray(FlowBuilder[]::new);
    }

    private static FlowBuilder build(Map<String, Object> flow) {
        FlowBuilder builder = FlowBuilder.flow((Long) flow.get("id"))
                .project((Long) flow.getOrDefault("projectId", 1L))
                .mode((String) flow.getOrDefault("enforcementMode", "ENFORCE"));
        if (Boolean.TRUE.equals(flow.get("sharesRequests"))) {
            builder.sharingRequests();
        }
        if (Boolean.FALSE.equals(flow.get("enabled"))) {
            builder.switchedOff();
        }
        for (Map<String, Object> stage : list(flow.get("stages"))) {
            List<String> settings = new ArrayList<>();
            stage.forEach((name, value) -> {
                settings.add(name);
                settings.add(
                        value instanceof String text
                                ? text
                                : new String(JsonWriter.write(value), StandardCharsets.UTF_8));
            });
            builder.stage((String) stage.get("name"), settings.toArray(String[]::new));
        }
        return builder;
    }

    // JSON has only texts as names.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    // The same. A file with something else in the list is wrong, and its test fails.
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }
}
