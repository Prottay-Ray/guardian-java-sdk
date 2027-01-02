package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class FirstLoad {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationRefresher.class);
    // A restart must not take much longer than usual while guardian-server is away.
    private static final Duration LONGEST_WAIT_WITH_FLOWS = Duration.ofSeconds(10);

    private final ConfigurationLoader loader;
    private final RefreshHistory history;
    private final FailureReport report;
    private final Clock clock;
    private final RandomGenerator random;
    private final Sleeper sleeper;

    FirstLoad(
            ConfigurationLoader loader, RefreshHistory history, FailureReport report, Timing timing, Sleeper sleeper) {
        this.loader = loader;
        this.history = history;
        this.report = report;
        this.clock = timing.clock();
        this.random = timing.random();
        this.sleeper = sleeper;
    }

    void run(Duration timeout) throws ConfigurationLoadException {
        Instant begin = clock.instant();
        Duration longestWait = timeout;
        StartPauses pauses = new StartPauses(random);
        while (true) {
            try {
                Instant attemptAt = clock.instant();
                loadOnce();
                history.succeeded(attemptAt, clock.instant());
                report.startSucceeded();
                return;
            } catch (ConfigurationLoadException exception) {
                history.failed(exception.getReason());
                /*
                 * Before the next attempt, because it decides how long to try. When the application only starts again,
                 * there is still the last one, and it stays.
                 */
                if (loader.current().isEmpty()) {
                    loader.loadSaved().ifPresent(backup -> {
                        history.startedFromSaved(backup.savedAt());
                        report.startedFrom(backup);
                    });
                }
                if (loader.current().isPresent() && longestWait.compareTo(LONGEST_WAIT_WITH_FLOWS) > 0) {
                    longestWait = LONGEST_WAIT_WITH_FLOWS;
                }
                Optional<Duration> pause = pauses.next(Duration.between(clock.instant(), begin.plus(longestWait)));
                if (!exception.getReason().isTemporary() || pause.isEmpty()) {
                    throw exception;
                }
                waitAfter(exception, pause.get());
            }
        }
    }

    // A defect in Guardian must not keep an application down that has saved flows.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void loadOnce() throws ConfigurationLoadException {
        try {
            loader.load();
        } catch (RuntimeException | LinkageError | StackOverflowError exception) {
            LOG.error("Loading the Guardian configuration failed unexpectedly", exception);
            throw new ConfigurationLoadException(
                    Reason.DEFECT, "Guardian failed unexpectedly with " + exception, exception);
        }
    }

    private void waitAfter(ConfigurationLoadException failure, Duration pause) throws ConfigurationLoadException {
        // Not a warning, because the next attempt mostly solves it. When none does, the end of the start says so.
        LOG.info(
                "Guardian has no answer with flows from guardian-server yet, and asks again in {} ms. {}",
                pause.toMillis(),
                failure.getMessage());
        try {
            sleeper.sleep(pause.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ConfigurationLoadException(Reason.UNREACHABLE, "The application is stopping", exception);
        }
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long milliseconds) throws InterruptedException;
    }
}
