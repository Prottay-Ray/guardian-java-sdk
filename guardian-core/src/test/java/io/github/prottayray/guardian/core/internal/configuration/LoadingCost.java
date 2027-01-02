package io.github.prottayray.guardian.core.internal.configuration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.CredentialSecret;
import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import io.github.prottayray.guardian.core.internal.expression.ExpressionCompiler;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationStore;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/*
 * Run it with ./gradlew measureLoading. Each measurement has a new Java process, because an application starts only
 * once. New results go to docs/java-sdk/performance.md of guardian.
 */
public final class LoadingCost {

    private static final int REPETITIONS = 5;
    private static final int VERSIONS = 5;
    private static final int STAGES = 5;
    private static final int REFRESHES = 50;
    private static final double NANOS_PER_MS = 1e6;
    private static final double BYTES_PER_KB = 1e3;

    private LoadingCost() {}

    // Starts the measurement, or one part of it in a process of its own.
    public static void main(String... arguments) throws Exception {
        if (arguments.length > 0) {
            measure(Integer.parseInt(arguments[0]));
            return;
        }
        for (int flows : new int[] {1, 20, 200}) {
            report(flows);
        }
    }

    private static void report(int flows) throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < REPETITIONS; i++) {
            lines.addAll(startProcess(flows));
        }
        Map<String, List<Double>> results = new LinkedHashMap<>();
        for (String line : lines) {
            String[] parts = line.split("=");
            results.computeIfAbsent(parts[0], name -> new ArrayList<>()).add(Double.valueOf(parts[1]));
        }
        System.out.println(flows + " flows");
        results.forEach((name, values) -> System.out.printf(
                "  %-44s %9.1f%n", name, values.stream().sorted().toList().get(values.size() / 2)));
    }

    private static List<String> startProcess(int flows) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        LoadingCost.class.getName(),
                        Integer.toString(flows))
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException(output);
        }
        return output.lines().filter(line -> line.matches("[^=]+=[0-9.E-]+")).toList();
    }

    private static void measure(int flows) throws Exception {
        Path file = Files.createTempFile("guardian-loading", ".json");
        Files.delete(file);
        try (Server server = new Server(flows)) {
            ConfigurationLoader loader = new ConfigurationLoader(
                    server.client(), List.of(storeIn(file)), false, Set.of(), Clock.systemUTC());
            print(
                    "the first expression, ms",
                    milliseconds(() -> new ExpressionCompiler()
                            .compile(ExpressionKind.REQUEST_MATCHER, "request.path == '/first'")));
            print("start, ms", milliseconds(loader::load));
            print("start, KB", server.takeKilobytes());
            print("older versions in the background, ms", milliseconds(loader::loadOlderVersions));
            print("older versions in the background, KB", server.takeKilobytes());
            measureUnchanged(loader);
            print("refresh without a change, KB", server.takeKilobytes() / REFRESHES);
            server.change();
            print("refresh after a change of one flow, ms", milliseconds(() -> refresh(loader)));
            print("refresh after a change of one flow, KB", server.takeKilobytes());
            print("saved file, KB", Files.size(file) / BYTES_PER_KB);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static ConfigurationStore storeIn(Path file) {
        return new ConfigurationFile(
                file,
                new ConfigurationFormat(
                        TestKeys.ring("k1"), FakeGuardianServer.SERVICE_NAME, null, FakeGuardianServer.CREDENTIAL_ID));
    }

    private static void measureUnchanged(ConfigurationLoader loader) throws Exception {
        double[] times = new double[REFRESHES];
        for (int i = 0; i < REFRESHES; i++) {
            times[i] = milliseconds(() -> refresh(loader));
        }
        Arrays.sort(times);
        print("refresh without a change, ms", times[REFRESHES / 2]);
    }

    private static void refresh(ConfigurationLoader loader) throws ConfigurationLoadException {
        loader.load();
        loader.loadOlderVersions();
    }

    private static double milliseconds(Step step) throws Exception {
        long begin = System.nanoTime();
        step.run();
        return (System.nanoTime() - begin) / NANOS_PER_MS;
    }

    private static void print(String name, double value) {
        System.out.println(name + "=" + value);
    }

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
    }

    // Has all answers ready, so that it takes no time itself.
    private static final class Server implements AutoCloseable {

        private final HttpServer http;
        private final int flows;
        private final Map<String, byte[]> versions = new HashMap<>();
        private final AtomicLong bytes = new AtomicLong();
        private byte[] settings;
        private int change;

        Server(int flows) throws IOException {
            this.flows = flows;
            for (int id = 1; id <= flows * VERSIONS; id++) {
                versions.put(SampleFlow.id(id).toString(), version(id));
            }
            settings = settings();
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            http.createContext("/sdk/v1/flows", this::answerSettings);
            http.createContext("/sdk/v1/flow-versions", this::answerVersions);
            http.start();
        }

        ConfigurationClient client() {
            return new ConfigurationClient(
                    new ServerConnection(
                            URI.create("http://127.0.0.1:" + http.getAddress().getPort()),
                            FakeGuardianServer.SERVICE_NAME,
                            FakeGuardianServer.CREDENTIAL_ID,
                            CredentialSecret.parse(FakeGuardianServer.SECRET).orElseThrow(),
                            null,
                            "instance-1"),
                    Duration.ofMinutes(1),
                    Clock.systemUTC());
        }

        void change() {
            change++;
            int id = flows * VERSIONS + change;
            versions.put(SampleFlow.id(id).toString(), version(id));
            settings = settings();
        }

        double takeKilobytes() {
            return bytes.getAndSet(0) / BYTES_PER_KB;
        }

        private int flowOf(int id) {
            return id > flows * VERSIONS ? 1 : (id - 1) / VERSIONS + 1;
        }

        // The last two stages belong to another service.
        private byte[] version(int id) {
            int flow = flowOf(id);
            FlowBuilder builder = FlowBuilder.flow(flow).version(id, id);
            for (int stage = 0; stage < STAGES; stage++) {
                String path = "/flow-" + flow + "/stage-" + stage;
                builder.stage(
                        path.substring(1),
                        "serviceName",
                        stage < 3 ? FakeGuardianServer.SERVICE_NAME : "payment-service",
                        "requestMatcher",
                        "request.method == 'POST' && request.path.startsWith('" + path + "/')",
                        "requestValidator",
                        "request.body.bookingId == context.bookingId && request.body.amount > " + flow
                                + " && request.query.version != '" + (stage == 0 ? id : 0) + "'",
                        "responseValidator",
                        "response.statusCode == 200 && response.body.total > " + (flow + stage));
            }
            return builder.build().version().getBytes(StandardCharsets.UTF_8);
        }

        private byte[] settings() {
            List<String> all = new ArrayList<>();
            for (int flow = 1; flow <= flows; flow++) {
                int newest = flow == 1 && change > 0 ? flows * VERSIONS + change : flow * VERSIONS;
                List<SampleFlow> its = new ArrayList<>();
                long previous = newest == flow * VERSIONS ? newest - 1 : flow * VERSIONS;
                its.add(FlowBuilder.flow(flow)
                        .version(newest, newest)
                        .stage("a")
                        .build()
                        .with("previousVersionId", previous));
                for (int id = (flow - 1) * VERSIONS + 1; id <= flow * VERSIONS; id++) {
                    if (id != newest) {
                        its.add(FlowBuilder.flow(flow)
                                .version(id, newest)
                                .stage("a")
                                .build());
                    }
                }
                all.addAll(SampleFlow.settings(its));
            }
            return """
                    {"contractVersion": "1", "snapshotId": "s%d", "deliveredAt": "%s",
                     "environment": {"id": 1, "name": "Development", "type": "DEVELOPMENT"},
                     "audienceId": null, "flows": [%s]}
                    """.formatted(change, Clock.systemUTC().instant(), String.join(",", all))
                    .getBytes(StandardCharsets.UTF_8);
        }

        private void answerSettings(HttpExchange exchange) throws IOException {
            if (("W/\"s" + change + '"').equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                exchange.sendResponseHeaders(304, -1);
                exchange.close();
            } else {
                respond(exchange, settings);
            }
        }

        private void answerVersions(HttpExchange exchange) throws IOException {
            String ids = exchange.getRequestURI().getQuery().substring("ids=".length());
            String items = Arrays.stream(ids.split(","))
                    .map(id -> new String(versions.get(id), StandardCharsets.UTF_8))
                    .collect(Collectors.joining(","));
            respond(exchange, ("{\"items\": [" + items + "]}").getBytes(StandardCharsets.UTF_8));
        }

        private void respond(HttpExchange exchange, byte[] content) throws IOException {
            byte[] body = FakeGuardianServer.pack(content);
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            bytes.addAndGet(body.length);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }

        @Override
        public void close() {
            http.stop(0);
        }
    }
}
