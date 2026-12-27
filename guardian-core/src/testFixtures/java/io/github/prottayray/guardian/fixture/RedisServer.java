package io.github.prottayray.guardian.fixture;

import io.github.prottayray.guardian.core.internal.redis.RedisState;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.containers.ContainerLaunchException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.AbstractWaitStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/** A real Redis in a container. */
public final class RedisServer implements AutoCloseable {

    private static final int PORT = 6379;
    private static final DockerImageName IMAGE = DockerImageName.parse(
            Objects.requireNonNullElse(System.getenv("GUARDIAN_TEST_REDIS_IMAGE"), "redis:8.2-alpine"));
    private static final int ATTEMPTS = 3;
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);
    private static final int PAUSE_MS = 20;
    private static final Pattern CALLS = Pattern.compile("cmdstat_([^:]+):calls=(\\d+)");

    private final GenericContainer<?> container;

    private RedisServer(GenericContainer<?> container) {
        this.container = container;
    }

    /**
     * Starts Redis.
     *
     * @param options as on its command line, such as {@code "--maxmemory", "2mb"}
     */
    public static RedisServer start(String... options) {
        String[] command = new String[options.length + 1];
        command[0] = "redis-server";
        System.arraycopy(options, 0, command, 1, options.length);
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withCommand(command)
                .withExposedPorts(PORT)
                // Docker opens the port a moment before Redis answers there.
                .waitingFor(new WaitAllStrategy()
                        .withStrategy(Wait.forLogMessage(".*Ready to accept connections.*", 1))
                        .withStrategy(new AnswerFromOutside()))
                .withStartupAttempts(ATTEMPTS)
                .withStartupTimeout(Duration.ofMinutes(2));
        container.start();
        return new RedisServer(container);
    }

    /** Starts Redis with TLS only. Both texts are in the PEM format. */
    public static RedisServer startWithTls(String certificate, String key) {
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withCopyToContainer(Transferable.of(certificate), "/tls/redis.crt")
                .withCopyToContainer(Transferable.of(key), "/tls/redis.key")
                .withCommand(
                        "redis-server",
                        "--port",
                        "0",
                        "--tls-port",
                        Integer.toString(PORT),
                        "--tls-cert-file",
                        "/tls/redis.crt",
                        "--tls-key-file",
                        "/tls/redis.key",
                        "--tls-auth-clients",
                        "no")
                .withExposedPorts(PORT)
                .waitingFor(new WaitAllStrategy()
                        .withStrategy(Wait.forLogMessage(".*Ready to accept connections.*", 1))
                        .withStrategy(Wait.forListeningPort()));
        container.start();
        return new RedisServer(container);
    }

    /**
     * Starts Redis together with a Sentinel, which calls it "main". Both ports are the same inside and outside, because
     * the Sentinel tells its clients the address that it uses itself.
     */
    public static RedisServer startWithSentinel() throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                return startWithSentinelOnFreePorts();
            } catch (ContainerLaunchException exception) {
                // Another program can take a port before Docker does.
                if (attempt == ATTEMPTS) {
                    throw exception;
                }
            }
        }
    }

    private static RedisServer startWithSentinelOnFreePorts() throws IOException {
        int port;
        int sentinelPort;
        // Both at the same time, so that they differ.
        try (ServerSocket one = new ServerSocket(0);
                ServerSocket other = new ServerSocket(0)) {
            port = one.getLocalPort();
            sentinelPort = other.getLocalPort();
        }
        String command = "redis-server --port " + port + " --daemonize yes && printf 'port " + sentinelPort
                + "\\nsentinel monitor main 127.0.0.1 " + port + " 1\\n' > /tmp/sentinel.conf"
                + " && exec redis-server /tmp/sentinel.conf --sentinel --protected-mode no";
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withCommand("sh", "-c", command)
                .withExposedPorts(sentinelPort, port)
                .waitingFor(new AnswerFromOutside());
        container.setPortBindings(List.of(port + ":" + port, sentinelPort + ":" + sentinelPort));
        container.start();
        return new RedisServer(container);
    }

    /**
     * Starts two Redis and a Sentinel, which calls their master "main". A Redis that is stopped starts again after two
     * seconds. All ports are the same inside and outside.
     */
    public static RedisServer startWithFailover(int port, int otherPort, int sentinelPort) {
        String restarting =
                "(while true; do redis-server --port %d --save '' --protected-mode no %s; sleep 2; done) & ";
        String command = restarting.formatted(port, "")
                + restarting.formatted(otherPort, "--replicaof 127.0.0.1 " + port)
                + "sleep 1; printf 'port " + sentinelPort + "\\nsentinel monitor main 127.0.0.1 " + port
                + " 1\\nsentinel down-after-milliseconds main 1000\\nsentinel failover-timeout main 5000\\n'"
                + " > /tmp/sentinel.conf && exec redis-server /tmp/sentinel.conf --sentinel --protected-mode no";
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withCommand("sh", "-c", command)
                .withExposedPorts(port, otherPort, sentinelPort);
        container.setPortBindings(
                List.of(port + ":" + port, otherPort + ":" + otherPort, sentinelPort + ":" + sentinelPort));
        container.start();
        return new RedisServer(container);
    }

    public String host() {
        return container.getHost();
    }

    public int port() {
        return container.getMappedPort(PORT);
    }

    /** The port of the Sentinel. */
    public int sentinelPort() {
        return container.getFirstMappedPort();
    }

    /**
     * Waits until Guardian is connected. It starts without Redis when its first attempt fails, as an application should,
     * and tries again after 5 seconds. A test that needs Redis from the beginning must not depend on this.
     */
    public static RedisStores awaitConnection(RedisStores stores) {
        long end = System.nanoTime() + LONGEST_WAIT.toNanos();
        while (stores.state() != RedisState.AVAILABLE) {
            if (System.nanoTime() - end > 0) {
                throw new IllegalStateException("Guardian has no connection to Redis: " + stores.state());
            }
            pause();
        }
        return stores;
    }

    private static void pause() {
        try {
            Thread.sleep(PAUSE_MS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    /** Runs redis-cli and returns the lines that it prints. */
    public List<String> cli(String... arguments) {
        String[] command = new String[arguments.length + 1];
        command[0] = "redis-cli";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        try {
            return container.execInContainer(command).getStdout().lines().toList();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    /** How often Redis ran each command since it started, without those that this method and new connections need. */
    public Map<String, Long> commands() {
        Map<String, Long> calls = new TreeMap<>();
        for (String line : cli("INFO", "commandstats")) {
            Matcher matcher = CALLS.matcher(line);
            if (matcher.lookingAt() && !matcher.group(1).matches("info|hello|ping|(client|command)[|].*")) {
                calls.put(matcher.group(1), Long.valueOf(matcher.group(2)));
            }
        }
        return calls;
    }

    @Override
    public void close() {
        container.close();
    }

    /**
     * Waits until Redis itself answers at every port of this computer that leads to it. An open port is not enough:
     * Docker accepts connections there before it can pass them on, and the port can belong to another program on one of
     * the addresses of {@code localhost}.
     */
    private static final class AnswerFromOutside extends AbstractWaitStrategy {

        private static final Duration LONGEST_ANSWER = Duration.ofSeconds(1);

        @Override
        protected void waitUntilReady() {
            for (int port : waitStrategyTarget.getLivenessCheckPortNumbers()) {
                long end = System.nanoTime() + LONGEST_WAIT.toNanos();
                while (!answers(waitStrategyTarget.getHost(), port)) {
                    if (System.nanoTime() - end > 0) {
                        throw new ContainerLaunchException("Redis does not answer at port " + port);
                    }
                    pause();
                }
            }
        }

        private static boolean answers(String host, int port) {
            int timeoutMs = (int) LONGEST_ANSWER.toMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), timeoutMs);
                socket.setSoTimeout(timeoutMs);
                socket.getOutputStream().write("PING\r\n".getBytes(StandardCharsets.US_ASCII));
                String answer =
                        new String(socket.getInputStream().readNBytes("+PONG".length()), StandardCharsets.US_ASCII);
                // The second one is the beginning of NOAUTH, from a Redis with a password.
                return "+PONG".equals(answer) || "-NOAU".equals(answer);
            } catch (IOException exception) {
                return false;
            }
        }
    }
}
