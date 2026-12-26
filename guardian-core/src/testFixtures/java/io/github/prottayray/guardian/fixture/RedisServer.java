package io.github.prottayray.guardian.fixture;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/** A real Redis in a container. */
public final class RedisServer implements AutoCloseable {

    private static final int PORT = 6379;
    private static final DockerImageName IMAGE = DockerImageName.parse(
            Objects.requireNonNullElse(System.getenv("GUARDIAN_TEST_REDIS_IMAGE"), "redis:8.2-alpine"));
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
                        .withStrategy(Wait.forListeningPort()))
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
                .withExposedPorts(PORT);
        container.start();
        return new RedisServer(container);
    }

    /**
     * Starts Redis together with a Sentinel, which calls it "main". Both ports are the same inside and outside, because
     * the Sentinel tells its clients the address that it uses itself.
     */
    public static RedisServer startWithSentinel(int port, int sentinelPort) {
        String command = "redis-server --port " + port + " --daemonize yes && printf 'port " + sentinelPort
                + "\\nsentinel monitor main 127.0.0.1 " + port + " 1\\n' > /tmp/sentinel.conf"
                + " && exec redis-server /tmp/sentinel.conf --sentinel --protected-mode no";
        GenericContainer<?> container =
                new GenericContainer<>(IMAGE).withCommand("sh", "-c", command).withExposedPorts(port, sentinelPort);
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
}
