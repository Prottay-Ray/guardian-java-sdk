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

    private final AtomicReference<@Nullable ScheduledExecutorService> executor = new AtomicReference<>();

    void start(Runnable refresh, RefreshTimes times) {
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
        started.scheduleWithFixedDelay(
                refresh, times.first().toMillis(), times.pause().toMillis(), TimeUnit.MILLISECONDS);
    }

    boolean isRunning() {
        return executor.get() != null;
    }

    /** Runs it once more after a pause. Does nothing when the thread is not running. */
    void execute(Runnable refresh, Duration pause) {
        ScheduledExecutorService running = executor.get();
        if (running != null) {
            running.schedule(refresh, pause.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Runs it once more after a random pause, because many instances can have the same reason at the same moment. */
    void executeWithin(Runnable refresh, Duration longestPause) {
        // Any thread can come here.
        execute(refresh, Duration.ofMillis(ThreadLocalRandom.current().nextLong(longestPause.toMillis())));
    }

    void stop() {
        ScheduledExecutorService running = executor.getAndSet(null);
        if (running != null) {
            running.shutdownNow();
        }
    }
}
