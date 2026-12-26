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
     * @throws ConfigurationLoadException when there is none and the settings require it
     */
    public void start() throws ConfigurationLoadException {
        loading.lock();
        try {
            loadFirst();
        } catch (ConfigurationLoadException exception) {
            // When the application only starts again, there is still the last one. It stays, as after any failed
            // refresh.
            // A rejected credential never leads to the saved one, because revoking it has to have an effect.
            if (loader.current().isEmpty() && exception.getReason().isTemporary()) {
                loader.loadSaved().ifPresent(history::startedFromSaved);
            }
            if (loader.current().isEmpty() && settings.requiredAtStartup()) {
                throw exception;
            }
            reportFailedRefresh(exception);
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
        Instant end = clock.instant().plus(settings.startupTimeout());
        long delayMs = FIRST_RETRY_DELAY_MS;
        while (true) {
            try {
                loader.load();
                history.succeeded(clock.instant());
                return;
            } catch (ConfigurationLoadException exception) {
                history.failed(exception.getReason());
                if (!exception.getReason().isTemporary()
                        || clock.instant().plusMillis(delayMs).isAfter(end)) {
                    throw exception;
                }
                LOG.info("Loading the Guardian configuration again in {} ms: {}", delayMs, exception.getMessage());
            }
            sleep(delayMs);
            delayMs = Math.min(delayMs * 2, LONGEST_RETRY_DELAY_MS);
        }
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
