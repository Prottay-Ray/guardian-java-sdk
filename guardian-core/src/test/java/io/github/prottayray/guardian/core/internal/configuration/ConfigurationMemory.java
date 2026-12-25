package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;

/**
 * Measures how much memory 50 flows with 20 versions of 15 stages need. Run it with {@code ./gradlew measureMemory}.
 * {@code docs/operation.md} has the results.
 */
public final class ConfigurationMemory {

    private static final int FLOWS = 50;
    private static final int VERSIONS = 20;
    private static final int STAGES = 15;
    private static final double BYTES_PER_MB = 1_000_000.0;

    private ConfigurationMemory() {}

    /** Starts the measurement. */
    public static void main(String... arguments) throws JsonException {
        // Loads the classes of CEL, which are not part of the result.
        load(1, 1, STAGES);
        report("Only the newest version of each flow", 1, 0);
        report("All versions have the same expressions", VERSIONS, 0);
        report("Each version changes the expressions of one stage", VERSIONS, 1);
        report("Each version changes all expressions", VERSIONS, STAGES);
    }

    private static void report(String name, int versions, int changedStages) throws JsonException {
        long before = usedMemory();
        long start = System.nanoTime();
        LoadedVersions loaded = load(FLOWS, versions, changedStages);
        double seconds = (System.nanoTime() - start) / 1e9;
        double used = (usedMemory() - before) / BYTES_PER_MB;
        Reference.reachabilityFence(loaded);
        System.out.printf("%-52s %6.1f MB, %.1f s%n", name, used, seconds);
    }

    private static LoadedVersions load(int flows, int versions, int changedStages) throws JsonException {
        LoadedVersions loaded = new LoadedVersions(FakeGuardianServer.SERVICE_NAME);
        for (int id = 0; id < flows * versions; id++) {
            loaded.add(TestConfiguration.json(version(id / versions, id % versions, id, changedStages)));
        }
        return loaded;
    }

    private static String version(int flow, int version, int id, int changedStages) {
        FlowBuilder builder = FlowBuilder.flow(flow + 1).version(id + 1, id + 1);
        for (int stage = 0; stage < STAGES; stage++) {
            // Another stage in each version, unless all of them change.
            boolean isChanged = version > 0 && (stage + STAGES - version % STAGES) % STAGES < changedStages;
            int limit = isChanged ? version : 0;
            builder.stage(
                    "flow-" + flow + "/stage-" + stage,
                    "requestMatcher",
                    "request.method == 'POST' && request.path.startsWith('/flow-" + flow + "/stage-" + stage
                            + "/') && request.query.limit != '" + limit + "'",
                    "requestValidator",
                    "request.body.bookingId == context.flow" + flow + "stage" + stage + ".bookingId"
                            + " && request.body.amount > " + limit,
                    "responseValidator",
                    "response.statusCode == 200 && response.body.flow" + flow + "stage" + stage + ".total > " + limit);
        }
        return builder.build().version();
    }

    private static long usedMemory() {
        for (int i = 0; i < 5; i++) {
            System.gc();
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }
}
