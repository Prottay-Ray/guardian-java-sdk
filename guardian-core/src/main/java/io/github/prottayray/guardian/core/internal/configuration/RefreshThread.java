package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/** The thread that refreshes the configuration. Spring can start a context again that it stopped, so this can too. */
final class RefreshThread {

    // Spreads the requests of instances that were started together.
    private static final double RANDOM_PART = 0.2;
    private static final long LONGEST_WAIT_FOR_OLDER_VERSIONS_MS = 10_000;

    private final AtomicReference<@Nullable ScheduledExecutorService> executor = new AtomicReference<>();

    void start(Runnable refresh, Duration interval) {
        long intervalMs = interval.toMillis();
        long delayMs = intervalMs
                - (long) (intervalMs * RANDOM_PART * ThreadLocalRandom.current().nextDouble());
        // The first refresh loads the older versions. Not all instances do this at the same moment.
        long firstDelayMs = (long) (Math.min(delayMs, LONGEST_WAIT_FOR_OLDER_VERSIONS_MS)
                * ThreadLocalRandom.current().nextDouble());
        // A request can ask for a refresh at the moment when the application stops. That must not fail the request.
        ScheduledExecutorService started = new ScheduledThreadPoolExecutor(
                1,
                task -> {
                    Thread thread = new Thread(task, "guardian-configuration");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.DiscardPolicy());
        executor.set(started);
        started.scheduleWithFixedDelay(refresh, firstDelayMs, delayMs, TimeUnit.MILLISECONDS);
    }

    boolean isRunning() {
        return executor.get() != null;
    }

    /** Does nothing when the thread is not running. */
    void execute(Runnable refresh) {
        ScheduledExecutorService running = executor.get();
        if (running != null) {
            running.execute(refresh);
        }
    }

    void stop() {
        ScheduledExecutorService running = executor.getAndSet(null);
        if (running != null) {
            running.shutdownNow();
        }
    }
}
