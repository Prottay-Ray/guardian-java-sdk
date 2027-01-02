package io.github.prottayray.guardian.spring.internal.redis;

import io.github.prottayray.guardian.core.internal.redis.RedisException;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.Delay;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Requests never wait until there is a connection. It is shared, so nobody closes it after using it.
@SuppressWarnings("PMD.CloseResource")
final class RedisConnector implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RedisConnector.class);
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(5);
    private static final int THREADS = 2;

    private final RedisSettings settings;
    private final ClientResources resources;
    private final RedisClient client;
    private final CountDownLatch firstAttempt = new CountDownLatch(1);
    private final AtomicReference<@Nullable StatefulRedisConnection<String, String>> connection =
            new AtomicReference<>();
    private final AtomicBoolean connecting = new AtomicBoolean();
    private final Set<String> reportedProblems = ConcurrentHashMap.newKeySet();
    private volatile String problem = "is not connected yet";
    private volatile boolean starting = true;
    private volatile boolean closed;

    RedisConnector(RedisSettings settings) {
        this.settings = settings;
        this.resources = DefaultClientResources.builder()
                .ioThreadPoolSize(THREADS)
                .computationThreadPoolSize(THREADS)
                .reconnectDelay(Delay.equalJitter(Duration.ZERO, LONGEST_PAUSE, 1, TimeUnit.MILLISECONDS))
                .build();
        this.client = RedisClient.create(resources);
        ClientOptions.Builder options = ClientOptions.builder()
                // A request that waits in a queue would only find out later that Redis is gone.
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(settings.connectTimeout())
                        .keepAlive(true)
                        .build());
        if (settings.ssl() != null) {
            options.sslOptions(settings.ssl());
        }
        client.setOptions(options.build());
        client.addListener(new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> lost) {
                if (!closed) {
                    schedule(RedisConnector.this::replaceIfLost);
                }
            }
        });
    }

    // Waits a moment for the first connection, so that the first requests already have it.
    void connect() {
        tryToConnect();
        try {
            if (!firstAttempt.await(settings.connectTimeout().toMillis() * 2, TimeUnit.MILLISECONDS)
                    || connection.get() == null) {
                // First, so that an attempt that ends right now reports its problem itself.
                starting = false;
                report(problem, "The application starts without it, and Guardian tries again");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            starting = false;
        }
    }

    /*
     * Says each problem once until there is a connection. The first one can hide the one that lasts: a network that is
     * not ready yet, for example, hides a wrong password.
     */
    private void report(String current, String consequence) {
        if (reportedProblems.add(current)) {
            LOG.warn(
                    "The Redis of Guardian at {} {}. {} every {} seconds. Until then, stages with server-side storage"
                            + " are not available",
                    settings,
                    current,
                    consequence,
                    LONGEST_PAUSE.toSeconds());
        }
    }

    boolean isConnected() {
        StatefulRedisConnection<String, String> current = connection.get();
        return current != null && current.isOpen();
    }

    RedisAsyncCommands<String, String> commands() throws RedisException {
        StatefulRedisConnection<String, String> current = connection.get();
        if (current == null) {
            throw new RedisException(problem);
        }
        return current.async();
    }

    // Replaces a connection that is of no use any more, unless another request has done it already.
    void replace(RedisAsyncCommands<String, String> dead, String reason) {
        StatefulRedisConnection<String, String> current = connection.get();
        if (current != null && dead.equals(current.async()) && connection.compareAndSet(current, null)) {
            problem = reason;
            try {
                current.closeAsync();
            } finally {
                tryToConnect();
            }
        }
    }

    /*
     * Lettuce reconnects at once after a short interruption, and sends what was not answered yet. In a longer outage, it
     * would wait longer each time and write every failure to the log, so Guardian connects itself.
     */
    private void replaceIfLost() {
        StatefulRedisConnection<String, String> current = connection.get();
        if (current != null && !current.isOpen()) {
            replace(current.async(), "closed the connection, and Guardian connects again");
        }
    }

    // The random part keeps many instances from coming back at the same moment.
    private void schedule(Runnable task) {
        long longest = LONGEST_PAUSE.toMillis();
        long pause = ThreadLocalRandom.current().nextLong(longest / 2, longest + 1);
        resources.eventExecutorGroup().schedule(task, pause, TimeUnit.MILLISECONDS);
    }

    // Each attempt has to end in finishAttempt, also after a defect, because nothing else would try again.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void tryToConnect() {
        if (!closed && connection.get() == null && connecting.compareAndSet(false, true)) {
            try {
                client.connectAsync(StringCodec.UTF8, settings.address())
                        .toCompletableFuture()
                        .whenComplete(this::finishAttempt);
            } catch (RuntimeException | LinkageError | StackOverflowError defect) {
                finishAttempt(null, defect);
            }
        }
    }

    // First what the next attempt needs, so that it comes whatever fails here.

    private void finishAttempt(
            @Nullable StatefulRedisConnection<String, String> established, @Nullable Throwable failure) {
        if (closed) {
            return;
        }
        if (established == null) {
            connecting.set(false);
            schedule(this::tryToConnect);
            String current = failure == null ? "cannot be reached" : LettuceScripts.describe(failure);
            problem = current;
            if (!starting) {
                report(current, "Guardian tries again");
            }
        } else {
            connection.set(established);
            connecting.set(false);
            // Has no effect, unless this connection was replaced a moment ago.
            tryToConnect();
            reportedProblems.clear();
            LOG.info("Connected to the Redis of Guardian at {}", settings);
        }
        firstAttempt.countDown();
    }

    @Override
    public void close() {
        closed = true;
        client.shutdown(0, 1, TimeUnit.SECONDS);
        resources.shutdown(0, 1, TimeUnit.SECONDS);
    }
}
