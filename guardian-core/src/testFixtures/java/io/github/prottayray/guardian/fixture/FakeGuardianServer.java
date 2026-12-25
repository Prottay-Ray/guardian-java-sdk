package io.github.prottayray.guardian.fixture;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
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
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Answers like {@code GET /sdk/v1/flow-versions} of guardian-server. It checks the signature with its own code, so
 * that a mistake of the SDK cannot hide itself.
 */
public final class FakeGuardianServer implements AutoCloseable {

    public static final String SERVICE_NAME = "booking-service";
    public static final String CREDENTIAL_ID = "42";
    public static final String SECRET = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

    private static final int OK = 200;
    private static final int NOT_MODIFIED = 304;
    private static final int UNAUTHORIZED = 401;
    private static final int CONFLICT = 409;
    private static final long ACCEPTED_CLOCK_DIFFERENCE_MS = 300_000;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Set<String> usedNonces = ConcurrentHashMap.newKeySet();
    private final Queue<HttpHandler> nextAnswers = new ConcurrentLinkedQueue<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    private volatile List<String> flowVersions = List.of();
    private volatile String contractVersion = "1";
    private volatile int pageSize = Integer.MAX_VALUE;

    private FakeGuardianServer(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public static FakeGuardianServer start() throws IOException {
        return new FakeGuardianServer(0);
    }

    /** Starts a server at the address of one that was closed. */
    public static FakeGuardianServer startAt(int port) throws IOException {
        return new FakeGuardianServer(port);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port();
    }

    /** Replaces the configuration. */
    public void publish(SampleFlow... newFlowVersions) {
        flowVersions = Arrays.stream(newFlowVersions).map(SampleFlow::json).toList();
    }

    public void setContractVersion(String contractVersion) {
        this.contractVersion = contractVersion;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    /** Answers the next request differently. Several calls apply to one request after the other. */
    public void answerNext(HttpHandler handler) {
        nextAnswers.add(handler);
    }

    public void answerNext(int status, String contentType, String body) {
        answerNext(exchange -> respond(exchange, status, contentType, body));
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
        if (!isSigned(exchange) || !isFresh(exchange) || !usedNonces.add(header(exchange, "X-Nonce"))) {
            respondProblem(exchange, UNAUTHORIZED, "SDK_AUTHENTICATION_FAILED");
            return;
        }
        List<String> delivered = flowVersions;
        String snapshotId = sha256(contractVersion + delivered + header(exchange, "X-Audience-ID"));
        String cursor = parameter(exchange, "cursor");
        boolean unchanged =
                cursor.isEmpty() && header(exchange, "If-None-Match").equals('"' + snapshotId + '"');
        requests.add(new Request(
                exchange.getRequestURI().toString(), header(exchange, "User-Agent"), unchanged ? NOT_MODIFIED : OK));
        if (unchanged) {
            exchange.sendResponseHeaders(NOT_MODIFIED, -1);
        } else if (!cursor.isEmpty() && !cursor.startsWith(snapshotId)) {
            respondProblem(exchange, CONFLICT, "SNAPSHOT_CHANGED");
        } else {
            int start = cursor.isEmpty() ? 0 : Integer.parseInt(cursor.substring(snapshotId.length() + 1));
            respond(exchange, OK, "application/json", page(exchange, delivered, snapshotId, start));
        }
    }

    private String page(HttpExchange exchange, List<String> delivered, String snapshotId, int start) {
        int end = (int) Math.min((long) start + pageSize, delivered.size());
        String audienceId = header(exchange, "X-Audience-ID");
        return """
                {"contractVersion": "%s", "snapshotId": "%s",
                 "environment": {"id": 1, "name": "Development", "type": "DEVELOPMENT"},
                 "deliveredAt": "%s", "audienceId": %s, "items": [%s], "nextCursor": %s}
                """.formatted(
                        contractVersion,
                        snapshotId,
                        Instant.now(),
                        audienceId.isEmpty() ? "null" : '"' + audienceId + '"',
                        String.join(",", delivered.subList(start, end)),
                        end < delivered.size() ? '"' + snapshotId + ":" + end + '"' : "null");
    }

    private static boolean isSigned(HttpExchange exchange) {
        String query = Objects.requireNonNullElse(exchange.getRequestURI().getRawQuery(), "");
        String signedText = String.join(
                "\n",
                "GUARDIAN-HMAC-SHA256-V1",
                exchange.getRequestMethod(),
                exchange.getRequestURI().getRawPath(),
                Arrays.stream(query.split("&")).sorted().collect(Collectors.joining("&")),
                sha256(""),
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

    private static String parameter(HttpExchange exchange, String name) {
        String query = Objects.requireNonNullElse(exchange.getRequestURI().getQuery(), "");
        return Arrays.stream(query.split("&"))
                .filter(parameter -> parameter.startsWith(name + "="))
                .map(parameter -> parameter.substring(name.length() + 1))
                .findFirst()
                .orElse("");
    }

    private static void respondProblem(HttpExchange exchange, int status, String code) throws IOException {
        respond(exchange, status, "application/problem+json", "{\"code\": \"" + code + "\"}");
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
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
