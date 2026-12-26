package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.StateReceiver;
import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion;
import io.github.prottayray.guardian.core.internal.configuration.VersionProblem.Kind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tells guardian-server how this instance is, so that the console can show people what does not work: versions that it
 * cannot use, stages without a handler, and which stages had requests.
 *
 * <p>It runs in the thread that refreshes the flows. Requests only leave a mark, and nothing depends on whether a report
 * arrives. Decision 39 has the reasons.
 */
public final class InstanceReporter {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceReporter.class);
    // guardian-server forgets the state after 15 minutes.
    private static final Duration LONGEST_SILENCE = Duration.ofMinutes(5);

    private final StateReceiver receiver;
    private final @Nullable String serverSideStorage;
    private final UnhandledStages unhandledStages;
    private final StageMatches matches = new StageMatches();
    private final Clock clock;

    private @Nullable InstanceState lastState;
    private Instant lastSent = Instant.EPOCH;
    private String refused = "";
    private boolean isFirstAttempt = true;
    private boolean hasFailed;

    /**
     * Creates a reporter.
     *
     * @param serverSideStorage the type of the store for runs that is configured, also while it is down, or null
     */
    public InstanceReporter(
            StateReceiver receiver, @Nullable String serverSideStorage, Handlers handlers, Clock clock) {
        this.receiver = receiver;
        this.serverSideStorage = serverSideStorage;
        this.unhandledStages = new UnhandledStages(handlers);
        this.clock = clock;
    }

    /** A request has done a stage. Any thread can call it, and it never waits. */
    public void stageDone(Stage stage) {
        unhandledStages.stageDone(stage);
    }

    /** Sends a report when something changed or the last one is old. Only one thread may call it. */
    // A defect here must not end the refreshes of the flows.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public void report(Configuration configuration) {
        try {
            Instant now = clock.instant();
            matches.collect(configuration);
            unhandledStages.search(configuration, now);
            InstanceState state = InstanceState.of(serverSideStorage, versionsOf(configuration, now));
            boolean isOld = !now.isBefore(lastSent.plus(LONGEST_SILENCE)) || now.isBefore(lastSent);
            if (isOld || !state.withoutMatches().equals(lastState)) {
                send(state, now);
            }
        } catch (ConfigurationLoadException exception) {
            // The matches stay for the next report.
            failed(exception);
        } catch (RuntimeException exception) {
            if (!hasFailed) {
                LOG.error("Reporting the state of this instance failed unexpectedly. Flows work as before", exception);
            }
            hasFailed = true;
        }
    }

    private void failed(ConfigurationLoadException exception) {
        // When many instances start together, guardian-server can be too busy for the first report. The next refresh
        // sends it again.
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
        boolean isAccepted = receiver.receive(json);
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

    private List<InstanceState.Version> versionsOf(Configuration configuration, Instant now) {
        Map<UUID, Kind> problems = configuration.unusableVersions().stream()
                .collect(Collectors.toMap(
                        UnusableVersion::versionId, version -> version.problem().kind(), (one, same) -> one));
        List<InstanceState.Version> versions = new ArrayList<>();
        for (Flow flow : configuration.flows()) {
            for (UUID id : flow.versionIdsForNewRuns(now)) {
                Kind problem = flow.version(id).isPresent() ? null : problems.getOrDefault(id, Kind.NOT_LOADED);
                versions.add(new InstanceState.Version(
                        id, problem == null ? null : problem.name(), unhandledStages.of(id), matches.of(id)));
            }
        }
        return versions;
    }
}
