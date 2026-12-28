package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/** The thread that refreshes the configuration. Spring can start a context again that it stopped, so this can too. */
final class RefreshThread {

    private final Timing timing;
    private final AtomicReference<@Nullable ScheduledExecutorService> executor = new AtomicReference<>();
    // Never more than one. Otherwise each refresh would lead to another one, and they would add up.
    private final AtomicReference<@Nullable Future<?>> extra = new AtomicReference<>();

    RefreshThread(Timing timing) {
        this.timing = timing;
    }

    void start(Runnable refresh, Duration interval) {
        RefreshTimes times = RefreshTimes.of(interval, timing.random());
        ScheduledExecutorService started = timing.executors().get();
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

    /** Runs it once more after a pause, unless something else runs it earlier and calls {@link #cancelExtra()}. */
    void executeExtra(Runnable refresh, Duration pause) {
        ScheduledExecutorService running = executor.get();
        if (running != null) {
            replaceExtra(running.schedule(refresh, pause.toMillis(), TimeUnit.MILLISECONDS));
        }
    }

    void cancelExtra() {
        replaceExtra(null);
    }

    private void replaceExtra(@Nullable Future<?> next) {
        Future<?> last = extra.getAndSet(next);
        if (last != null) {
            // It can be the one that runs now, which has to go on.
            last.cancel(false);
        }
    }

    void stop() {
        ScheduledExecutorService running = executor.getAndSet(null);
        if (running != null) {
            running.shutdownNow();
        }
    }
}
