package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the configuration up to date in the background. Requests only read {@link #current()}, which never waits.
 */
public final class ConfigurationRefresher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    private static final long FIRST_RETRY_DELAY_MS = 500;
    private static final long LONGEST_RETRY_DELAY_MS = 5_000;
    // Spreads the requests of instances that were started together.
    private static final double RANDOM_PART = 0.2;

    private final ConfigurationClient client;
    private final ConfigurationCompiler compiler;
    private final RefreshSettings settings;
    private final Clock clock;
    private final ScheduledExecutorService executor;

    private volatile @Nullable Configuration current;
    // Only used by the thread that loads.
    private Optional<Reason> lastFailure = Optional.empty();

    public ConfigurationRefresher(ConfigurationClient client, RefreshSettings settings, Clock clock) {
        this.client = client;
        this.compiler = new ConfigurationCompiler(clock);
        this.settings = settings;
        this.clock = clock;
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "guardian-configuration");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The configuration to use now. Empty until the first load succeeded. */
    public Optional<Configuration> current() {
        return Optional.ofNullable(current);
    }

    /**
     * Loads the first configuration, and refreshes it from then on.
     *
     * @throws ConfigurationLoadException when there is none and the settings require it
     */
    public void start() throws ConfigurationLoadException {
        try {
            loadFirst();
        } catch (ConfigurationLoadException exception) {
            if (settings.requiredAtStartup()) {
                throw exception;
            }
            lastFailure = Optional.of(exception.getReason());
            LOG.warn(
                    "No Guardian configuration. Requests are NOT checked until it can be loaded. {}",
                    exception.getMessage());
        }
        long intervalMs = settings.interval().toMillis();
        long delayMs = intervalMs
                - (long) (intervalMs * RANDOM_PART * ThreadLocalRandom.current().nextDouble());
        executor.scheduleWithFixedDelay(this::refresh, delayMs, delayMs, TimeUnit.MILLISECONDS);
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
                load();
                return;
            } catch (ConfigurationLoadException exception) {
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
            load();
            if (lastFailure.isPresent()) {
                LOG.info("The Guardian configuration can be loaded again");
                lastFailure = Optional.empty();
            }
        } catch (ConfigurationLoadException exception) {
            if (!executor.isShutdown()) {
                reportFailedRefresh(exception);
            }
        } catch (RuntimeException exception) {
            LOG.error("Refreshing the Guardian configuration failed unexpectedly", exception);
        }
    }

    // One warning for each problem, not one for every refresh.
    private void reportFailedRefresh(ConfigurationLoadException exception) {
        if (!lastFailure.equals(Optional.of(exception.getReason()))) {
            lastFailure = Optional.of(exception.getReason());
            LOG.warn(
                    "The Guardian configuration cannot be refreshed. {} {}",
                    current == null
                            ? "Requests are NOT checked until it can be loaded."
                            : "The last valid one stays in use.",
                    exception.getMessage());
        }
    }

    private void load() throws ConfigurationLoadException {
        Configuration known = current;
        Optional<ConfigurationDocument> document = client.load(known == null ? null : known.snapshotId());
        if (document.isPresent()) {
            Configuration loaded = compile(document.get(), known);
            current = loaded;
            report(loaded);
        }
    }

    private Configuration compile(ConfigurationDocument document, @Nullable Configuration known)
            throws ConfigurationLoadException {
        try {
            return compiler.compile(document, known);
        } catch (JsonException exception) {
            throw new ConfigurationLoadException(
                    Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
        }
    }

    private static void report(Configuration loaded) {
        LOG.info(
                "Loaded Guardian configuration {} for environment {} with {} flows",
                loaded.snapshotId(),
                loaded.environment().name(),
                loaded.flows().size());
        loaded.unusableVersions()
                .forEach(unusable -> LOG.error(
                        "Version {} of flow \"{}\" (flow {}) cannot be used. {}",
                        unusable.versionNumber(),
                        unusable.flowName(),
                        unusable.flowId(),
                        unusable.problem()));
    }
}
