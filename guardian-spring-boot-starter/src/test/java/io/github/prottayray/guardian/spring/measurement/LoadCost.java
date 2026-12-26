package io.github.prottayray.guardian.spring.measurement;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/**
 * Compares an application with and without Guardian under load, over real connections. Run it with
 * {@code ./gradlew measureLoad}. {@code docs/operation.md} has the results.
 */
public final class LoadCost {

    private static final int RATE = Integer.getInteger("rate", 3_000);
    private static final int ROUNDS = 4;
    private static final int SECONDS = 2;
    private static final int WARM_UP_SECONDS = 6;
    private static final double MILLISECOND = 1_000_000.0;
    private static final double KILOBYTE = 1_024.0;

    private static final Map<String, List<String>> CASES = new LinkedHashMap<>();

    static {
        CASES.put("No flow", List.of("/products"));
        CASES.put("CLIENT", List.of("/flow-1/stage-1", "/flow-1/stage-2"));
        CASES.put("SERVER", List.of("/flow-2/stage-1", "/flow-2/stage-2"));
    }

    private LoadCost() {}

    /** Starts the measurement. The arguments are more properties for both applications. */
    public static void main(String... arguments) throws IOException, InterruptedException {
        try (RedisServer redis = RedisServer.start();
                FakeGuardianServer server = FakeGuardianServer.start()) {
            server.publish(RequestCost.flows().toArray(SampleFlow[]::new));
            List<String> common = List.of(
                    "guardian.redis.host=" + redis.host(),
                    "guardian.redis.port=" + redis.port(),
                    // How the application behaves is not the question here, so nothing may fail.
                    "guardian.redis.timeout=5s",
                    "logging.level.root=warn");
            try (ApplicationProcess with = start(server, "with", common, arguments);
                    ApplicationProcess without =
                            start(server, "without", List.of("guardian.enabled=false"), arguments)) {
                for (ApplicationProcess application : List.of(with, without)) {
                    for (List<String> paths : CASES.values()) {
                        new Clients(200, RATE).run(application.port(), paths, WARM_UP_SECONDS);
                    }
                }
                for (int connections : new int[] {200, 1_000}) {
                    System.out.printf("%n%d connections, %d requests in a second%n", connections, RATE);
                    for (Map.Entry<String, List<String>> user : CASES.entrySet()) {
                        compare(user.getKey(), user.getValue(), connections, with, without);
                    }
                }
                System.out.printf(
                        "%nMemory after the load: %.0f MB with Guardian, %.0f MB without%n",
                        megabytes(with.usage(true).get("heap")),
                        megabytes(without.usage(true).get("heap")));
            }
        }
    }

    private static ApplicationProcess start(
            FakeGuardianServer server, String name, List<String> properties, String... arguments)
            throws IOException, InterruptedException {
        File log = File.createTempFile("guardian-" + name, ".log");
        return ApplicationProcess.start(
                server.url(),
                log,
                Stream.concat(properties.stream(), Arrays.stream(arguments)).toList());
    }

    // In turns, so that whatever else the computer does affects both.
    private static void compare(
            String name, List<String> paths, int connections, ApplicationProcess with, ApplicationProcess without)
            throws IOException, InterruptedException {
        Total guarded = new Total();
        Total plain = new Total();
        for (int round = 0; round < ROUNDS; round++) {
            guarded.add(with, paths, connections);
            plain.add(without, paths, connections);
        }
        guarded.print(name + " with");
        plain.print(name + " without");
    }

    private static double megabytes(long bytes) {
        return bytes / KILOBYTE / KILOBYTE;
    }

    /** All rounds of one application together. */
    private static final class Total {

        private final Map<String, Long> used = new LinkedHashMap<>();
        private LongStream times = LongStream.empty();

        void add(ApplicationProcess application, List<String> paths, int connections)
                throws IOException, InterruptedException {
            Map<String, Long> before = application.usage(false);
            Clients.Result result = new Clients(connections, RATE).run(application.port(), paths, SECONDS);
            Map<String, Long> after = application.usage(false);
            if (!result.answers().keySet().equals(Set.of("200"))) {
                throw new IllegalStateException("Not all requests succeeded: " + result.answers());
            }
            after.forEach((key, value) -> used.merge(key, value - before.get(key), Long::sum));
            times = LongStream.concat(times, Arrays.stream(result.times()));
        }

        void print(String name) {
            long[] sorted = times.sorted().toArray();
            System.out.printf(
                    "%-16s median %.2f ms, 99%% %.2f ms, processor %.3f ms, garbage %.0f KB, collecting it %.4f ms%n",
                    name,
                    sorted[sorted.length / 2] / MILLISECOND,
                    sorted[sorted.length * 99 / 100] / MILLISECOND,
                    used.get("cpuNs") / MILLISECOND / sorted.length,
                    used.get("allocated") / KILOBYTE / sorted.length,
                    (double) used.get("garbageMs") / sorted.length);
        }
    }
}
