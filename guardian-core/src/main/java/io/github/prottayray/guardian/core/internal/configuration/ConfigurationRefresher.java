package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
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
    // Spreads the requests of instances that were started together.
    private static final double RANDOM_PART = 0.2;
    private static final long LONGEST_WAIT_FOR_OLDER_VERSIONS_MS = 10_000;
    private static final Duration EARLY_REFRESH_PAUSE = Duration.ofSeconds(5);

    private final ConfigurationLoader loader;
    private final RefreshSettings settings;
    private final Clock clock;
    private final ScheduledExecutorService executor;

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
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "guardian-configuration");
            thread.setDaemon(true);
            return thread;
        });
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
            executor.execute(this::refresh);
        }
    }

    /**
     * Loads the first configuration, and refreshes it from then on. Versions that only older runs need are loaded in
     * the background, or as soon as a request needs one.
     *
     * @throws ConfigurationLoadException when there is none and the settings require it
     */
    public void start() throws ConfigurationLoadException {
        try {
            loadFirst();
        } catch (ConfigurationLoadException exception) {
            // A rejected credential never leads to the saved one, because revoking it has to have an effect.
            Optional<Instant> savedAt = exception.getReason().isTemporary() ? loader.loadSaved() : Optional.empty();
            savedAt.ifPresent(history::startedFromSaved);
            if (savedAt.isEmpty() && settings.requiredAtStartup()) {
                throw exception;
            }
            reportFailedRefresh(exception);
        }
        long intervalMs = settings.interval().toMillis();
        long delayMs = intervalMs
                - (long) (intervalMs * RANDOM_PART * ThreadLocalRandom.current().nextDouble());
        // The first refresh loads the older versions. Not all instances do this at the same moment.
        long firstDelayMs = (long) (Math.min(delayMs, LONGEST_WAIT_FOR_OLDER_VERSIONS_MS)
                * ThreadLocalRandom.current().nextDouble());
        executor.scheduleWithFixedDelay(this::refresh, firstDelayMs, delayMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        executor.shutdownNow();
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
        try {
            loader.load();
            loader.loadOlderVersions();
            history.succeeded(clock.instant());
            if (reportedFailure.isPresent()) {
                LOG.info("The Guardian configuration can be loaded again");
                reportedFailure = Optional.empty();
            }
        } catch (ConfigurationLoadException exception) {
            if (!executor.isShutdown()) {
                history.failed(exception.getReason());
                reportFailedRefresh(exception);
            }
        } catch (RuntimeException exception) {
            history.failed(Reason.DEFECT);
            LOG.error("Refreshing the Guardian configuration failed unexpectedly", exception);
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
