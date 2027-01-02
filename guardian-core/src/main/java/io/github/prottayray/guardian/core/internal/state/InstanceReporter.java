package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.StateReceiver;
import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.log.Defects;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/*
 * Tells guardian-server how this instance is, so that the console can show people what does not work: versions that it
 * cannot use, stages without a handler, and which stages had requests.
 *
 * It runs in the thread that refreshes the flows. Requests only leave a mark, and nothing depends on whether a report
 * arrives. Decision 39 has the reasons.
 */
public final class InstanceReporter {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceReporter.class);
    // guardian-server forgets the state after 15 minutes.
    private static final Duration LONGEST_SILENCE = Duration.ofMinutes(5);
    // After this many failures in a row, a report no longer goes out at every refresh.
    private static final int MOST_QUICK_ATTEMPTS = 3;

    private final StateReceiver receiver;
    private final @Nullable String serverSideStorage;
    private final UnhandledStages unhandledStages;
    private final StageMatches matches = new StageMatches();
    private final Clock clock;

    private @Nullable InstanceState lastState;
    private Instant lastSent = Instant.EPOCH;
    private Instant lastAttempt = Instant.EPOCH;
    private int failedAttempts;
    private String refused = "";
    private boolean isFirstAttempt = true;
    private boolean hasFailed;

    // serverSideStorage is the type of the configured store for runs, also while it is down, or null.
    public InstanceReporter(
            StateReceiver receiver, @Nullable String serverSideStorage, Handlers handlers, Clock clock) {
        this.receiver = receiver;
        this.serverSideStorage = serverSideStorage;
        this.unhandledStages = new UnhandledStages(handlers);
        this.clock = clock;
    }

    // Any thread can call it, and it never waits.
    public void stageDone(Stage stage) {
        unhandledStages.stageDone(stage);
    }

    /*
     * Sends a report when something changed, when a stage had its first request, or when the last report is old. Only
     * one thread may call it. Returns false when guardian-server did not take the last one that it was sent. A defect
     * here must not end the refreshes of the flows.
     */
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public boolean report(Configuration configuration) {
        try {
            Instant now = clock.instant();
            matches.collect(configuration);
            unhandledStages.search(configuration);
            InstanceState state = InstanceState.of(
                    serverSideStorage, new ReportedVersions(unhandledStages, matches).of(configuration));
            boolean mayTry = failedAttempts < MOST_QUICK_ATTEMPTS || isOld(lastAttempt, now);
            if (mayTry && isNeeded(state, now)) {
                send(state, now);
            }
        } catch (ConfigurationLoadException exception) {
            // The matches stay for the next report.
            failed(exception);
        } catch (RuntimeException | LinkageError | StackOverflowError exception) {
            if (!hasFailed) {
                Defects.writeInBackground(
                        LOG,
                        "Reporting the state of this instance failed unexpectedly. Flows work as before",
                        exception);
            }
            hasFailed = true;
        }
        return failedAttempts == 0;
    }

    private boolean isNeeded(InstanceState state, Instant now) {
        return isOld(lastSent, now)
                || !state.withoutMatches().equals(lastState)
                // Somebody who tries a new flow is waiting for it.
                || matches.hasFirstRequest(state);
    }

    private static boolean isOld(Instant time, Instant now) {
        // Also when the clock was put back.
        return !now.isBefore(time.plus(LONGEST_SILENCE)) || now.isBefore(time);
    }

    private void failed(ConfigurationLoadException exception) {
        /*
         * When many instances start together, guardian-server can be too busy for the first report. The next refresh
         * sends it again.
         */
        boolean canPass = isFirstAttempt && exception.getReason() == Reason.UNAVAILABLE;
        isFirstAttempt = false;
        // When the application stops, nobody has to know.
        if (canPass || hasFailed || Thread.currentThread().isInterrupted()) {
            return;
        }
        hasFailed = true;
        LOG.warn(
                "guardian-server did not get the state of this instance, so the console cannot show it. Flows work as"
                        + " before. {}",
                exception.getMessage());
    }

    private void send(InstanceState state, Instant now) throws ConfigurationLoadException {
        String json = state.toJson();
        if (json.equals(refused)) {
            return;
        }
        lastAttempt = now;
        failedAttempts++;
        boolean isAccepted = receiver.receive(json);
        failedAttempts = 0;
        isFirstAttempt = false;
        // Also when it was refused, because the matches could be the reason.
        matches.sent(state);
        boolean isNew = refused.isEmpty();
        refused = isAccepted ? "" : json;
        lastState = state.withoutMatches();
        lastSent = now;
        if (!isAccepted && isNew) {
            LOG.warn(
                    "guardian-server does not understand what this instance reports about itself, so the console cannot"
                            + " show it. Flows work as before. Use the same version of guardian-server and of this SDK");
        }
        hasFailed = false;
    }
}
