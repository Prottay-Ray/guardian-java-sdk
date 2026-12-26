package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks one request against flows. */
public final class RequestCheck {

    private final RunSource runs;
    private final StageMatcher matcher;
    private final NewRuns newRuns;
    private final SentRunCheck sentRunCheck;
    private final RunOwners owners;
    private final RunLookup lookup;

    /**
     * Prepares the check.
     *
     * @param request what expressions read as {@code request}
     * @param runs finds the runs that the client sent
     * @param store locks and reads the runs with server-side storage
     * @param owners knows who sent the request
     * @param now the time of this instance. For a run in the store, the time of the store counts instead
     */
    public RequestCheck(Map<String, ?> request, RunSource runs, RunStore store, RunOwners owners, Instant now) {
        this.runs = runs;
        this.owners = owners;
        this.matcher = new StageMatcher(request);
        StageLocks locks = new StageLocks(store);
        this.newRuns = new NewRuns(request, matcher, locks, owners, now);
        RunCheck runCheck = new RunCheck(request, newRuns, owners);
        this.lookup = new RunLookup(request, matcher, store, locks, runCheck);
        this.sentRunCheck = new SentRunCheck(matcher, store, locks, runCheck, lookup, now);
    }

    /**
     * Checks a flow. Empty when the request does not belong to it. A result that can move a run on has its lock, and
     * whoever receives it has to save or release it.
     */
    public Optional<FlowResult> check(Flow flow) {
        if (!flow.enabled() || !matcher.belongsTo(flow)) {
            return Optional.empty();
        }
        // Before anything else, so that the time of the answer does not show whether there is a run.
        String unknown = owners.identifyCaller(flow);
        if (unknown != null) {
            return flow.enforcementMode() == EnforcementMode.DISABLED
                    ? Optional.empty()
                    : Optional.of(FlowResult.unavailable(flow, unknown));
        }
        FoundRun found = runs.find(flow.id());
        Problem problem = problemWith(flow, found);
        if (problem == null) {
            return sentRunCheck.check(flow, found);
        }
        return lookup.isNeeded(flow, found.isNothingSent())
                ? lookup.check(flow, found.isNothingSent())
                : newRuns.startOr(flow, problem);
    }

    private @Nullable Problem problemWith(Flow flow, FoundRun found) {
        if (found.problem() != null) {
            return new Problem(Rule.RUN, found.problem());
        }
        // A run in the store is checked when it is read.
        return found.run() == null ? null : owners.problemWith(flow, found.run(), false);
    }
}
