package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Requests only read current(), which never waits.
public final class ConfigurationRefresher implements ConfigurationSource, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    private static final Duration EARLY_REFRESH_PAUSE = Duration.ofSeconds(5);
    // Many instances can have a reason for one more refresh at the same moment.
    private static final Duration LONGEST_PAUSE_AFTER_START = Duration.ofSeconds(5);

    private final ConfigurationLoader loader;
    private final RefreshSettings settings;
    private final Clock clock;
    private final RefreshThread thread;
    private final QuickRefreshes quickRefreshes;

    // After a restart, the last load of the time before may still be ending.
    private final Lock loading = new ReentrantLock();
    private final AtomicLong nextEarlyRefresh = new AtomicLong(System.nanoTime());
    private final RefreshHistory history = new RefreshHistory();
    private final FailureReport report;
    private final FirstLoad firstLoad;
    private final AtomicReference<String> startedElsewhere = new AtomicReference<>("");
    private volatile Predicate<Configuration> reporter = configuration -> true;

    // The stores are in the order in which they are read. Nothing is loaded before start().
    public ConfigurationRefresher(
            ConfigurationDelivery delivery, List<ConfigurationStore> stores, RefreshSettings settings, Clock clock) {
        this(delivery, stores, settings, Timing.of(clock));
    }

    ConfigurationRefresher(
            ConfigurationDelivery delivery, List<ConfigurationStore> stores, RefreshSettings settings, Timing timing) {
        this.loader = new ConfigurationLoader(
                delivery, stores, settings.hasServerSideStorage(), settings.monitoredFlows(), timing.clock());
        this.settings = settings;
        this.clock = timing.clock();
        this.thread = new RefreshThread(timing);
        this.quickRefreshes = new QuickRefreshes(settings.hasServerSideStorage(), timing.random());
        this.report = new FailureReport(settings.interval());
        this.firstLoad = new FirstLoad(loader, history, report, timing, Thread::sleep);
    }

    @Override
    public Optional<Configuration> current() {
        return loader.current();
    }

    public RefreshHistory history() {
        return history;
    }

    // The listener runs in the thread that loads. Call this before start().
    public void tell(Consumer<Configuration> listener) {
        loader.tell(listener);
    }

    /*
     * Runs in the thread that refreshes, after every success. Call this before start(). The task returns false when
     * guardian-server did not take what it sent. Then the next refresh comes at the usual time.
     */
    public void afterRefresh(Predicate<Configuration> task) {
        reporter = task;
    }

    @Override
    public Instant askedAt() {
        return history.askedAt();
    }

    @Override
    public void versionStartedElsewhere(String snapshotId) {
        // The first look is cheap, because every request of such a run comes here.
        if (!snapshotId.equals(startedElsewhere.get()) && !snapshotId.equals(startedElsewhere.getAndSet(snapshotId))) {
            thread.executeWithin(this::refresh, LONGEST_PAUSE_AFTER_START);
        }
    }

    @Override
    public void refreshSoon() {
        long now = System.nanoTime();
        long next = nextEarlyRefresh.get();
        // Many requests can ask at the same time, and what is missing can stay missing.
        if (now - next >= 0 && nextEarlyRefresh.compareAndSet(next, now + EARLY_REFRESH_PAUSE.toNanos())) {
            thread.execute(this::refresh, Duration.ZERO);
        }
    }

    /*
     * Versions that only older runs need are loaded in the background, or as soon as a request needs one. Can be called
     * again after close().
     *
     * When guardian-server gives no configuration, for whatever reason, the saved one is used. Decision 3 explains why
     * this also holds for a credential that it refuses. Throws when there is no saved one either and the settings
     * require one.
     */
    public void start() throws ConfigurationLoadException {
        loading.lock();
        try {
            firstLoad.run(settings.startupTimeout());
        } catch (ConfigurationLoadException exception) {
            if (loader.current().isEmpty() && settings.requiredAtStartup()) {
                throw exception;
            }
            report.startFailed(exception, loader.current().isPresent(), clock.instant());
        } finally {
            loading.unlock();
        }
        thread.start(this::refresh, settings.interval());
    }

    @Override
    public void close() {
        thread.stop();
        loader.disconnect();
    }

    // A defect must not end the refreshes, because nothing would start them again.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void refresh() {
        loading.lock();
        try {
            // This one does the same. When it fails, guardian-server gets the usual time to recover.
            thread.cancelExtra();
            try {
                Instant begin = clock.instant();
                loader.load();
                loader.loadOlderVersions();
                history.succeeded(begin, clock.instant());
                report.refreshSucceeded();
                loader.current()
                        .filter(reporter)
                        .flatMap(used -> quickRefreshes.pauseAfter(used, loader.hasToConfirm(), clock.instant()))
                        .ifPresent(pause -> thread.executeExtra(this::refresh, pause));
            } catch (ConfigurationLoadException exception) {
                if (thread.isRunning()) {
                    history.failed(exception.getReason());
                    report.refreshFailed(exception, loader.current().isPresent());
                }
            }
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            history.failed(Reason.DEFECT);
            Defects.writeInBackground(LOG, "Refreshing the Guardian configuration failed unexpectedly", defect);
        } finally {
            if (!thread.isRunning()) {
                // After close(), this refresh may have made a new connection, which nobody else would let go of.
                loader.disconnect();
            }
            loading.unlock();
        }
    }
}
