package io.github.prottayray.guardian.fixture;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Answers SDKs like guardian-server. It checks the signature with its own code, so that a mistake of the SDK cannot
 * hide itself.
 */
public final class FakeGuardianServer implements AutoCloseable {

    public static final String SERVICE_NAME = "booking-service";
    public static final String CREDENTIAL_ID = "42";
    public static final String SECRET = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

    private static final int OK = 200;
    private static final int NO_CONTENT = 204;
    private static final int NOT_MODIFIED = 304;
    private static final int UNAUTHORIZED = 401;
    private static final int BAD_REQUEST = 400;
    private static final int NOT_FOUND = 404;
    private static final int UNAVAILABLE = 503;
    private static final int MAX_VERSIONS = 100;
    private static final long ACCEPTED_CLOCK_DIFFERENCE_MS = 300_000;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Set<String> usedNonces = ConcurrentHashMap.newKeySet();
    private final Queue<HttpHandler> nextAnswers = new ConcurrentLinkedQueue<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<String> reports = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    private volatile List<SampleFlow> flowVersions = List.of();
    private volatile String contractVersion = "1";
    private volatile boolean failsForVersions;

    private FakeGuardianServer(int port, SampleFlow... flows) throws IOException {
        flowVersions = List.of(flows);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public static FakeGuardianServer start() throws IOException {
        return new FakeGuardianServer(0);
    }

    /** Starts a server at the address of one that was closed. It never answers without these flows. */
    public static FakeGuardianServer startAt(int port, SampleFlow... flows) throws IOException {
        return new FakeGuardianServer(port, flows);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port();
    }

    /** Replaces the configuration. */
    public void publish(SampleFlow... newFlowVersions) {
        flowVersions = List.of(newFlowVersions);
    }

    public void setContractVersion(String contractVersion) {
        this.contractVersion = contractVersion;
    }

    /** Delivers settings, but no versions. */
    public void failForVersions(boolean fails) {
        failsForVersions = fails;
    }

    /** Answers the next request differently. Several calls apply to one request after the other. */
    public void answerNext(HttpHandler handler) {
        nextAnswers.add(handler);
    }

    public void answerNext(int status, String contentType, String body) {
        answerNext(exchange -> respond(exchange, status, contentType, body));
    }

    /** The bodies of all reports of instances, in their order. */
    public List<String> reports() {
        return List.copyOf(reports);
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            HttpHandler nextAnswer = nextAnswers.poll();
            if (nextAnswer == null) {
                answer(exchange);
            } else {
                nextAnswer.handle(exchange);
            }
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        if (!isSigned(exchange, body) || !isFresh(exchange) || !usedNonces.add(header(exchange, "X-Nonce"))) {
            respondProblem(exchange, UNAUTHORIZED, "SDK_AUTHENTICATION_FAILED");
            return;
        }
        switch (exchange.getRequestURI().getPath()) {
            case "/sdk/v1/flows" -> answerSettings(exchange);
            case "/sdk/v1/flow-versions" -> answerVersions(exchange);
            case "/sdk/v1/instance-state" -> {
                if (!"POST".equals(exchange.getRequestMethod())
                        || !"application/json".equals(header(exchange, "Content-Type"))) {
                    respondProblem(exchange, BAD_REQUEST, "INVALID_REQUEST");
                    return;
                }
                reports.add(new String(body, StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(NO_CONTENT, -1);
            }
            default -> respondProblem(exchange, NOT_FOUND, "NOT_FOUND");
        }
    }

    private void answerSettings(HttpExchange exchange) throws IOException {
        String audienceId = header(exchange, "X-Audience-ID");
        String flows = String.join(",", SampleFlow.settings(flowVersions));
        String snapshotId = sha256(contractVersion + flows + audienceId);
        boolean unchanged = header(exchange, "If-None-Match").equals("W/\"" + snapshotId + '"');
        remember(exchange, unchanged ? NOT_MODIFIED : OK);
        if (unchanged) {
            exchange.sendResponseHeaders(NOT_MODIFIED, -1);
            return;
        }
        respond(exchange, OK, "application/json", """
                {"contractVersion": "%s", "snapshotId": "%s", "deliveredAt": "%s",
                 "environment": {"id": 1, "name": "Development", "type": "DEVELOPMENT"},
                 "audienceId": %s, "flows": [%s]}
                """.formatted(
                        contractVersion,
                        snapshotId,
                        Instant.now(),
                        audienceId.isEmpty() ? "null" : '"' + audienceId + '"',
                        flows));
    }

    private void answerVersions(HttpExchange exchange) throws IOException {
        if (failsForVersions) {
            respondProblem(exchange, UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
            return;
        }
        String query = exchange.getRequestURI().getRawQuery();
        List<String> ids = List.of(query.substring("ids=".length()).split(","));
        if (ids.size() > MAX_VERSIONS) {
            respondProblem(exchange, BAD_REQUEST, "VALIDATION_FAILED");
            return;
        }
        remember(exchange, OK);
        String items = flowVersions.stream()
                .filter(version -> ids.contains(version.versionId()))
                .map(SampleFlow::version)
                .collect(Collectors.joining(","));
        respond(exchange, OK, "application/json", "{\"items\": [" + items + "]}");
    }

    private void remember(HttpExchange exchange, int status) {
        requests.add(new Request(exchange.getRequestURI().toString(), header(exchange, "User-Agent"), status));
    }

    private static boolean isSigned(HttpExchange exchange, byte[] body) {
        String query = Objects.requireNonNullElse(exchange.getRequestURI().getRawQuery(), "");
        String signedText = String.join(
                "\n",
                "GUARDIAN-HMAC-SHA256-V1",
                exchange.getRequestMethod(),
                exchange.getRequestURI().getRawPath(),
                Arrays.stream(query.split("&")).sorted().collect(Collectors.joining("&")),
                sha256(new String(body, StandardCharsets.UTF_8)),
                header(exchange, "X-Service-Name"),
                header(exchange, "X-Credential-ID"),
                header(exchange, "X-Timestamp"),
                header(exchange, "X-Nonce"),
                header(exchange, "X-Instance-Identifier"),
                header(exchange, "X-Audience-ID"));
        return header(exchange, "X-Service-Name").equals(SERVICE_NAME)
                && header(exchange, "X-Credential-ID").equals(CREDENTIAL_ID)
                && header(exchange, "X-Signature").equals(hmac(signedText));
    }

    private static boolean isFresh(HttpExchange exchange) {
        long difference = System.currentTimeMillis() - Long.parseLong(header(exchange, "X-Timestamp"));
        return Math.abs(difference) <= ACCEPTED_CLOCK_DIFFERENCE_MS;
    }

    private static String header(HttpExchange exchange, String name) {
        return Objects.requireNonNullElse(exchange.getRequestHeaders().getFirst(name), "");
    }

    private static void respondProblem(HttpExchange exchange, int status, String code) throws IOException {
        respond(exchange, status, "application/problem+json", "{\"code\": \"" + code + "\"}");
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (header(exchange, "Accept-Encoding").equals("gzip")) {
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            bytes = pack(bytes);
        }
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    /** Packs a body as guardian-server does. */
    public static byte[] pack(byte[] body) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream output = new GZIPOutputStream(packed)) {
            output.write(body);
        }
        return packed.toByteArray();
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String hmac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(SECRET), "HmacSHA256"));
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** A signed request that was answered. */
    public record Request(String uri, String userAgent, int status) {}
}
