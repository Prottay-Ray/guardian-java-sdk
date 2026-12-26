package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the configuration up to date in the background. Requests only read {@link #current()}, which never waits.
 */
public final class ConfigurationRefresher implements ConfigurationSource, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    private static final long FIRST_RETRY_DELAY_MS = 500;
    private static final long LONGEST_RETRY_DELAY_MS = 5_000;
    // A restart must not take much longer than usual while guardian-server is away.
    private static final Duration LONGEST_WAIT_WITH_FLOWS = Duration.ofSeconds(10);
    private static final Duration EARLY_REFRESH_PAUSE = Duration.ofSeconds(5);

    private final ConfigurationLoader loader;
    private final RefreshSettings settings;
    private final Clock clock;
    private final RefreshThread thread = new RefreshThread();

    // After a restart, the last load of the time before may still be ending.
    private final Lock loading = new ReentrantLock();
    private final AtomicLong nextEarlyRefresh = new AtomicLong(System.nanoTime());
    private final RefreshHistory history = new RefreshHistory();
    // Only used by the thread that loads.
    private Optional<Reason> reportedFailure = Optional.empty();
    // When the flows that the application started with were saved. Empty when they came from guardian-server.
    private Optional<Instant> savedAt = Optional.empty();

    /**
     * Creates the refresher. Nothing is loaded before {@link #start()}.
     *
     * @param store where to save the configuration, or null
     */
    public ConfigurationRefresher(
            ConfigurationDelivery delivery, @Nullable ConfigurationStore store, RefreshSettings settings, Clock clock) {
        this.loader = new ConfigurationLoader(delivery, store, settings.hasRedis(), clock);
        this.settings = settings;
        this.clock = clock;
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

    @Override
    public void refreshSoon() {
        long now = System.nanoTime();
        long next = nextEarlyRefresh.get();
        // Many requests can ask at the same time, and what is missing can stay missing.
        if (now - next >= 0 && nextEarlyRefresh.compareAndSet(next, now + EARLY_REFRESH_PAUSE.toNanos())) {
            thread.execute(this::refresh);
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
            loadFirst();
        } catch (ConfigurationLoadException exception) {
            if (loader.current().isEmpty() && settings.requiredAtStartup()) {
                throw exception;
            }
            reportFailedStart(exception);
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

    private void loadFirst() throws ConfigurationLoadException {
        Instant begin = clock.instant();
        Duration longestWait = settings.startupTimeout();
        long delayMs = FIRST_RETRY_DELAY_MS;
        while (true) {
            try {
                loadOnce();
                history.succeeded(clock.instant());
                savedAt = Optional.empty();
                return;
            } catch (ConfigurationLoadException exception) {
                history.failed(exception.getReason());
                // Before the next attempt, because it decides how long to try. When the application only starts again,
                // there is still the last one, and it stays.
                if (loader.current().isEmpty()) {
                    useSaved();
                }
                if (loader.current().isPresent() && longestWait.compareTo(LONGEST_WAIT_WITH_FLOWS) > 0) {
                    longestWait = LONGEST_WAIT_WITH_FLOWS;
                }
                if (!exception.getReason().isTemporary()
                        || clock.instant().plusMillis(delayMs).isAfter(begin.plus(longestWait))) {
                    throw exception;
                }
                LOG.info("Loading the Guardian configuration again in {} ms: {}", delayMs, exception.getMessage());
            }
            sleep(delayMs);
            delayMs = Math.min(delayMs * 2, LONGEST_RETRY_DELAY_MS);
        }
    }

    // A defect in Guardian must not keep an application down that has saved flows.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void loadOnce() throws ConfigurationLoadException {
        try {
            loader.load();
        } catch (RuntimeException exception) {
            throw new ConfigurationLoadException(
                    Reason.DEFECT, "Guardian failed unexpectedly with " + exception, exception);
        }
    }

    private void useSaved() {
        savedAt = loader.loadSaved();
        savedAt.ifPresent(history::startedFromSaved);
    }

    private static void sleep(long delayMs) throws ConfigurationLoadException {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ConfigurationLoadException(Reason.UNREACHABLE, "The application is stopping", exception);
        }
    }

    // An unexpected error must not end the refreshes, because nothing would start them again.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void refresh() {
        loading.lock();
        try {
            loader.load();
            loader.loadOlderVersions();
            history.succeeded(clock.instant());
            savedAt = Optional.empty();
            if (reportedFailure.isPresent()) {
                LOG.info("The Guardian configuration can be loaded again");
                reportedFailure = Optional.empty();
            }
        } catch (ConfigurationLoadException exception) {
            if (thread.isRunning()) {
                history.failed(exception.getReason());
                reportFailedRefresh(exception);
            }
        } catch (RuntimeException exception) {
            history.failed(Reason.DEFECT);
            LOG.error("Refreshing the Guardian configuration failed unexpectedly", exception);
        } finally {
            loading.unlock();
        }
    }

    private void reportFailedStart(ConfigurationLoadException exception) {
        if (savedAt.isEmpty()) {
            reportFailedRefresh(exception);
            return;
        }
        reportedFailure = Optional.of(exception.getReason());
        LOG.error(
                "guardian-server gave this application no flows, so it uses those that were saved in {} at {}, {} hours"
                        + " ago. Until this is solved, no change in the console has an effect here, also not switching a"
                        + " flow off. {}. {} Guardian tries again every {} seconds",
                loader.placeOfSaved(),
                savedAt.get(),
                Duration.between(savedAt.get(), clock.instant()).toHours(),
                exception.getMessage(),
                exception.getReason().advice(),
                settings.interval().toSeconds(),
                // Only the stack trace of a defect helps anybody.
                exception.getReason() == Reason.DEFECT ? exception : null);
    }

    // One warning for each problem, not one for every refresh.
    private void reportFailedRefresh(ConfigurationLoadException exception) {
        if (!reportedFailure.equals(Optional.of(exception.getReason()))) {
            reportedFailure = Optional.of(exception.getReason());
            LOG.warn(
                    "The Guardian configuration cannot be loaded. {} {}",
                    loader.current().isEmpty()
                            ? "Requests are NOT checked until it can be loaded."
                            : "The last valid one stays in use.",
                    exception.getMessage());
        }
    }
}
