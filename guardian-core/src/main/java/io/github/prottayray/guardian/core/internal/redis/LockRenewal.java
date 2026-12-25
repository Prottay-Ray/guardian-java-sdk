package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** Keeps the locks of all requests that are being handled. */
final class LockRenewal implements AutoCloseable {

    // Twice before a lock would end, so that one lost renewal does no harm.
    static final Duration INTERVAL = LockedRun.DURATION.dividedBy(3);

    private static final Logger LOG = LoggerFactory.getLogger(LockRenewal.class);
    private static final Duration LONGEST = Duration.ofHours(1);

    private final Set<LockedRun> locks = ConcurrentHashMap.newKeySet();
    private final LimitedLog log;
    private final ScheduledExecutorService executor;

    LockRenewal(LimitedLog log) {
        this.log = log;
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "guardian-locks");
            thread.setDaemon(true);
            return thread;
        });
    }

    LockRenewal start() {
        long interval = INTERVAL.toMillis();
        executor.scheduleAtFixedRate(this::renewAll, interval, interval, TimeUnit.MILLISECONDS);
        return this;
    }

    void add(LockedRun lock) {
        locks.add(lock);
    }

    void remove(LockedRun lock) {
        locks.remove(lock);
    }

    // An unexpected error must not end the renewals, because nothing would start them again.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    void renewAll() {
        for (LockedRun lock : locks) {
            try {
                if (lock.isOlderThan(LONGEST)) {
                    // Whatever happened to this request, its user must be able to go on.
                    log.write(
                            LOG,
                            Level.WARN,
                            "A request keeps its run for more than an hour, so its lock is not renewed any more");
                    remove(lock);
                } else {
                    lock.renew();
                }
            } catch (RuntimeException exception) {
                log.writeDefect(LOG, "Renewing a lock failed unexpectedly", exception);
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
