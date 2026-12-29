package io.github.prottayray.guardian.core.internal.redis;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/*
 * Stops asking Redis for a moment when it fails again and again. Otherwise every request would wait for it, until the
 * application has no threads left.
 */
final class PausingScripts {

    static final int FAILURES_BEFORE_PAUSE = 5;
    static final Duration PAUSE = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(PausingScripts.class);

    private final ScriptRunner runner;
    private final LongSupplier nanoTime;
    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicLong pauseEndsAt = new AtomicLong();

    PausingScripts(ScriptRunner runner, LongSupplier nanoTime) {
        this.runner = runner;
        this.nanoTime = nanoTime;
    }

    // A clock that never jumps. Tests replace it.
    long nanoTime() {
        return nanoTime.getAsLong();
    }

    // Fails at once during a pause.
    List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException {
        requireNoPause();
        return runNow(script, keys, arguments);
    }

    /*
     * For a request whose handler has already done its work: also during a pause, and once more when it fails. Redis
     * may have run the script the first time although it did not answer in time, so the script has to notice that.
     */
    List<String> runTwice(Script script, List<String> keys, List<String> arguments) throws RedisException {
        try {
            return runNow(script, keys, arguments);
        } catch (RedisException exception) {
            return runNow(script, keys, arguments);
        }
    }

    private List<String> runNow(Script script, List<String> keys, List<String> arguments) throws RedisException {
        try {
            List<String> answer = runner.run(script, keys, arguments);
            reportSuccess();
            return answer;
        } catch (RedisException exception) {
            reportFailure(exception);
            throw exception;
        }
    }

    // Also during a pause. Never waits.
    void sendOnce(Script script, List<String> keys, List<String> arguments) {
        runner.send(script, keys, arguments);
    }

    // For what is sent again and again. Does nothing during a pause, so that nothing piles up.
    void send(Script script, List<String> keys, List<String> arguments) {
        if (!isPaused()) {
            runner.send(script, keys, arguments);
        }
    }

    RedisState state() {
        if (isFailing()) {
            return RedisState.PAUSED;
        }
        return runner.isConnected() ? RedisState.AVAILABLE : RedisState.DISCONNECTED;
    }

    private boolean isFailing() {
        return failures.get() >= FAILURES_BEFORE_PAUSE;
    }

    private boolean isPaused() {
        return isFailing() && nanoTime() - pauseEndsAt.get() < 0;
    }

    private void requireNoPause() throws RedisException {
        if (!isFailing()) {
            return;
        }
        boolean isConnected = runner.isConnected();
        if (!isConnected) {
            // The first request with a new connection does not have to wait for the end of the pause.
            pauseEndsAt.set(nanoTime());
        }
        long end = pauseEndsAt.get();
        // After a pause, one request tries again. The others still do not wait.
        if (!isConnected || nanoTime() - end < 0 || !pauseEndsAt.compareAndSet(end, nanoTime() + PAUSE.toNanos())) {
            throw new RedisException(
                    "failed " + FAILURES_BEFORE_PAUSE + " times in a row and is not asked for a moment");
        }
    }

    private void reportSuccess() {
        if (failures.getAndSet(0) >= FAILURES_BEFORE_PAUSE) {
            LOG.info("Redis answers again. Stages with server-side storage work");
        }
    }

    private void reportFailure(RedisException exception) {
        pauseEndsAt.set(nanoTime() + PAUSE.toNanos());
        if (failures.incrementAndGet() == FAILURES_BEFORE_PAUSE) {
            LOG.error(
                    "Redis {}. This was failure {} in a row, so Guardian asks only once every {} seconds until it works"
                            + " again. Stages with server-side storage are not available, and enforced flows answer them with"
                            + " 503. Everything else works",
                    exception.getMessage(),
                    FAILURES_BEFORE_PAUSE,
                    PAUSE.toSeconds());
        }
    }
}
