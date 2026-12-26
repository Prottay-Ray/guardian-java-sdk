package io.github.prottayray.guardian.spring.measurement;

import io.github.prottayray.guardian.fixture.BrokenNetwork;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Hours in minutes. New versions of all flows arrive every second, and Redis and guardian-server fail in every way, while
 * users send all kinds of requests. Shows what the application holds after each round. Run it with
 * {@code ./gradlew measureEndurance}. {@code docs/operation.md} has the results.
 */
public final class Endurance implements AutoCloseable {

    private static final int ROUNDS = Integer.getInteger("rounds", 5);
    private static final int FLOWS = 10;
    private static final int VERSIONS_IN_USE = 5;
    private static final long PAUSE_MS = 1_000;
    // Longer than Guardian leaves Redis alone after failures.
    private static final long RECOVERY_MS = 12_000;

    private final RedisServer redis;
    private final BrokenNetwork network;
    private final int[] redisPorts;
    private final Users users = new Users();
    private FakeGuardianServer server;
    private int lastVersion;

    private Endurance(RedisServer redis, int... redisPorts) throws IOException {
        this.redis = redis;
        this.redisPorts = redisPorts;
        this.network = new BrokenNetwork(redis.host(), redisPorts[0]);
        this.server = FakeGuardianServer.start();
        publish();
    }

    /** Starts the measurement. The arguments are more properties for the application. */
    public static void main(String... arguments) throws IOException, InterruptedException {
        int[] ports = freePorts(3);
        try (RedisServer redis = RedisServer.startWithFailover(ports[0], ports[1], ports[2]);
                Endurance endurance = new Endurance(redis, ports)) {
            endurance.run(List.of(arguments));
        }
    }

    private static int[] freePorts(int count) throws IOException {
        List<ServerSocket> sockets = new ArrayList<>();
        for (int number = 0; number < count; number++) {
            sockets.add(new ServerSocket(0));
        }
        int[] ports = sockets.stream().mapToInt(ServerSocket::getLocalPort).toArray();
        for (ServerSocket socket : sockets) {
            socket.close();
        }
        return ports;
    }

    private void run(List<String> arguments) throws IOException, InterruptedException {
        // One application finds Redis through the Sentinel, and the network of the other one can break.
        try (ApplicationProcess sentinel = start(
                        "sentinel",
                        arguments,
                        "guardian.redis.sentinel.master=main",
                        "guardian.redis.sentinel.nodes=" + redis.host() + ":" + redisPorts[2]);
                ApplicationProcess direct =
                        start("direct", arguments, "guardian.redis.url=redis://127.0.0.1:" + network.port())) {
            for (int round = 0; round <= ROUNDS; round++) {
                breakEverything(direct, sentinel);
                Thread.sleep(RECOVERY_MS);
                System.out.printf("%nRound %d, %d versions of each flow so far%n", round, lastVersion);
                System.out.println("  Network  " + describe(direct.usage(true)) + ", " + check(direct));
                System.out.println("  Sentinel " + describe(sentinel.usage(true)) + ", " + check(sentinel));
                System.out.println("  Redis: " + connectionsOfRedis() + " connections, answers: " + users.answers());
            }
        }
    }

    private ApplicationProcess start(String name, List<String> arguments, String... properties)
            throws IOException, InterruptedException {
        File log = File.createTempFile("guardian-" + name, ".log");
        System.out.println("The log of the application is " + log);
        List<String> all = new ArrayList<>(List.of(properties));
        all.addAll(List.of("guardian.configuration.refresh-interval=1s", "logging.level.root=warn"));
        all.addAll(arguments);
        return ApplicationProcess.start(server.url(), log, all);
    }

    private void breakEverything(ApplicationProcess... applications) throws IOException, InterruptedException {
        for (ApplicationProcess application : applications) {
            users.start(application.port());
        }
        network.delay(300);
        publishRepeatedly();
        network.repair();
        publishRepeatedly();
        network.killSilently();
        publishRepeatedly();
        network.cut();
        publishRepeatedly();
        network.repair();
        redis.cli("-p", Integer.toString(redisPorts[2]), "SENTINEL", "FAILOVER", "main");
        publishRepeatedly();
        int port = server.port();
        server.close();
        Thread.sleep(2 * PAUSE_MS);
        server = FakeGuardianServer.startAt(port);
        publishRepeatedly();
        redis.cli("-p", Integer.toString(redisPorts[0]), "SHUTDOWN", "NOSAVE");
        publishRepeatedly();
        users.stop();
        leadToMaster();
    }

    // The network follows the master, as the name of a managed Redis does.
    private void leadToMaster() {
        String port = redis.cli("-p", Integer.toString(redisPorts[2]), "SENTINEL", "GET-MASTER-ADDR-BY-NAME", "main")
                .get(1);
        network.leadTo(redis.host(), Integer.parseInt(port));
    }

    private void publishRepeatedly() throws InterruptedException {
        for (int number = 0; number < 4; number++) {
            publish();
            Thread.sleep(PAUSE_MS);
            leadToMaster();
        }
    }

    /** Every version has expressions of its own. Runs keep the last ones. */
    private void publish() {
        lastVersion++;
        server.publish(IntStream.rangeClosed(1, FLOWS)
                .boxed()
                .flatMap(flow -> IntStream.rangeClosed(Math.max(1, lastVersion - VERSIONS_IN_USE), lastVersion)
                        .mapToObj(version -> flow(flow, version)))
                .toArray(SampleFlow[]::new));
    }

    private SampleFlow flow(int flow, int version) {
        String check = "request.path != '/version-" + flow + "-" + version + "'";
        String storage = flow == 1 ? "CLIENT" : "SERVER";
        FlowBuilder builder = FlowBuilder.flow(flow)
                .version(flow * 1_000_000L + version, flow * 1_000_000L + lastVersion)
                .stage(
                        "flow-" + flow + "/stage-1",
                        "storagePolicy",
                        storage,
                        "requestValidator",
                        check,
                        flow == 3 ? "indexParams" : "ttlMs",
                        flow == 3 ? "{'id': [context.id]}" : "60000");
        if (flow == 3) {
            return builder.stage(
                            "flow-3/stage-2",
                            "storagePolicy",
                            storage,
                            "resolutionPolicy",
                            "IDENTIFIER_ONLY",
                            "lookupParams",
                            "{'id': [request.body.id]}")
                    .stage("flow-3/stage-3")
                    .build();
        }
        return builder.stage("flow-" + flow + "/stage-2", "storagePolicy", storage, "requestValidator", check)
                .stage("flow-" + flow + "/stage-3")
                .build();
    }

    /** After every round, all flows have to work again. */
    private static String check(ApplicationProcess application) throws IOException {
        List<Integer> statuses = new ArrayList<>();
        try (Connection connection = new Connection(application.port())) {
            for (int flow = 1; flow <= FLOWS; flow++) {
                String body = "{\"id\": " + System.nanoTime() + "}";
                Connection.Answer first = connection.send("POST", "/flow-" + flow + "/stage-1", "", body);
                Connection.Answer second =
                        connection.send("POST", "/flow-" + flow + "/stage-2", first.cookieHeader(), body);
                statuses.add(first.status());
                statuses.add(second.status());
            }
        }
        return statuses.stream().allMatch(status -> status == 200) ? "all flows work" : "FLOWS FAIL: " + statuses;
    }

    private static String describe(Map<String, Long> usage) {
        return "heap %.1f MB, other memory %.1f MB, %d threads, %d files"
                .formatted(
                        usage.get("heap") / 1_048_576.0,
                        usage.get("nonHeap") / 1_048_576.0,
                        usage.get("threads"),
                        usage.getOrDefault("files", 0L));
    }

    private long connectionsOfRedis() {
        return IntStream.of(redisPorts[0], redisPorts[1])
                .mapToLong(port -> redis.cli("-p", Integer.toString(port), "CLIENT", "LIST", "TYPE", "normal").stream()
                        .filter(line -> line.contains("lib-name=Lettuce"))
                        .count())
                .sum();
    }

    @Override
    public void close() throws IOException {
        network.close();
        server.close();
    }
}
