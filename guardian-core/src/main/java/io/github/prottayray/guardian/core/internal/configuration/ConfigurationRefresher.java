package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the configuration up to date in the background. Requests only read {@link #current()}, which never waits.
 */
public final class ConfigurationRefresher implements ConfigurationSource, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    private static final Duration EARLY_REFRESH_PAUSE = Duration.ofSeconds(5);
    // Many instances can have a reason for one more refresh at the same moment.
    private static final Duration LONGEST_PAUSE_TO_CONFIRM = Duration.ofSeconds(2);
    private static final Duration LONGEST_PAUSE_AFTER_START = Duration.ofSeconds(5);

    private final ConfigurationLoader loader;
    private final RefreshSettings settings;
    private final Clock clock;
    private final RefreshThread thread = new RefreshThread();

    // After a restart, the last load of the time before may still be ending.
    private final Lock loading = new ReentrantLock();
    private final AtomicLong nextEarlyRefresh = new AtomicLong(System.nanoTime());
    private final RefreshHistory history = new RefreshHistory();
    private final FailureReport report;
    private final FirstLoad firstLoad;
    private final RandomGenerator random;
    private final AtomicReference<String> startedElsewhere = new AtomicReference<>("");
    private volatile Consumer<Configuration> reporter = configuration -> {};

    /**
     * Creates the refresher. Nothing is loaded before {@link #start()}.
     *
     * @param stores where to save the configuration, in the order in which they are read
     */
    public ConfigurationRefresher(
            ConfigurationDelivery delivery, List<ConfigurationStore> stores, RefreshSettings settings, Clock clock) {
        // Not Random, whose first numbers are alike when the seeds are, as with instances that start at the same
        // moment.
        this(delivery, stores, settings, clock, new SplittableRandom());
    }

    ConfigurationRefresher(
            ConfigurationDelivery delivery,
            List<ConfigurationStore> stores,
            RefreshSettings settings,
            Clock clock,
            RandomGenerator random) {
        this.loader = new ConfigurationLoader(
                delivery, stores, settings.hasServerSideStorage(), settings.monitoredFlows(), clock);
        this.settings = settings;
        this.clock = clock;
        this.random = random;
        this.report = new FailureReport(settings.interval());
        this.firstLoad = new FirstLoad(loader, history, report, clock, random, Thread::sleep);
    }

    @Override
    public Optional<Configuration> current() {
        return loader.current();
    }

    /** How loading went so far. */
    public RefreshHistory history() {
        return history;
    }

    /** Tells somebody about every new configuration, in the thread that loads it. Call it before {@link #start()}. */
    public void tell(Consumer<Configuration> listener) {
        loader.tell(listener);
    }

    /**
     * Runs something after every successful refresh, in the same thread. No request waits for that thread. Call it before
     * {@link #start()}.
     */
    public void afterRefresh(Consumer<Configuration> task) {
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

    /**
     * Loads the first configuration, and refreshes it from then on. Versions that only older runs need are loaded in
     * the background, or as soon as a request needs one. Can be called again after {@link #close()}.
     *
     * <p>When guardian-server gives none, for whatever reason, the saved one is used. Decision 3 explains why this also
     * holds for a credential that it refuses.
     *
     * @throws ConfigurationLoadException when there is no saved one either and the settings require one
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
        thread.start(this::refresh, RefreshTimes.of(settings.interval(), random));
    }

    @Override
    public void close() {
        thread.stop();
        loader.disconnect();
    }

    // An unexpected error must not end the refreshes, because nothing would start them again.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void refresh() {
        loading.lock();
        try {
            Instant begin = clock.instant();
            loader.load();
            loader.loadOlderVersions();
            history.succeeded(begin, clock.instant());
            report.refreshSucceeded();
            loader.current().ifPresent(reporter);
            if (loader.hasToConfirm()) {
                thread.executeWithin(this::refresh, LONGEST_PAUSE_TO_CONFIRM);
            }
        } catch (ConfigurationLoadException exception) {
            if (thread.isRunning()) {
                history.failed(exception.getReason());
                report.refreshFailed(exception, loader.current().isPresent());
            }
        } catch (RuntimeException exception) {
            history.failed(Reason.DEFECT);
            LOG.error("Refreshing the Guardian configuration failed unexpectedly", exception);
        } finally {
            loading.unlock();
        }
    }
}
