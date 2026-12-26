package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loads the first configuration, and tries again for some time when that fails. */
record FirstLoad(ConfigurationLoader loader, RefreshHistory history, FailureReport report, Clock clock) {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    private static final long FIRST_RETRY_DELAY_MS = 500;
    private static final long LONGEST_RETRY_DELAY_MS = 5_000;
    // A restart must not take much longer than usual while guardian-server is away.
    private static final Duration LONGEST_WAIT_WITH_FLOWS = Duration.ofSeconds(10);

    void run(Duration timeout) throws ConfigurationLoadException {
        Instant begin = clock.instant();
        Duration longestWait = timeout;
        long delayMs = FIRST_RETRY_DELAY_MS;
        while (true) {
            try {
                loadOnce();
                history.succeeded(clock.instant());
                report.startSucceeded();
                return;
            } catch (ConfigurationLoadException exception) {
                history.failed(exception.getReason());
                // Before the next attempt, because it decides how long to try. When the application only starts again,
                // there is still the last one, and it stays.
                if (loader.current().isEmpty()) {
                    loader.loadSaved().ifPresent(backup -> {
                        history.startedFromSaved(backup.savedAt());
                        report.startedFrom(backup);
                    });
                }
                if (loader.current().isPresent() && longestWait.compareTo(LONGEST_WAIT_WITH_FLOWS) > 0) {
                    longestWait = LONGEST_WAIT_WITH_FLOWS;
                }
                if (!exception.getReason().isTemporary()
                        || clock.instant().plusMillis(delayMs).isAfter(begin.plus(longestWait))) {
                    throw exception;
                }
                waitAfter(exception, delayMs);
            }
            delayMs = Math.min(delayMs * 2, LONGEST_RETRY_DELAY_MS);
        }
    }

    // A defect in Guardian must not keep an application down that has saved flows.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void loadOnce() throws ConfigurationLoadException {
        try {
            loader.load();
        } catch (RuntimeException exception) {
            LOG.error("Loading the Guardian configuration failed unexpectedly", exception);
            throw new ConfigurationLoadException(
                    Reason.DEFECT, "Guardian failed unexpectedly with " + exception, exception);
        }
    }

    private static void waitAfter(ConfigurationLoadException failure, long delayMs) throws ConfigurationLoadException {
        LOG.info("Loading the Guardian configuration again in {} ms: {}", delayMs, failure.getMessage());
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ConfigurationLoadException(Reason.UNREACHABLE, "The application is stopping", exception);
        }
    }
}
