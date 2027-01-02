package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class RequestCheck {

    private final RunSource runs;
    private final StageMatcher matcher;
    private final NewRuns newRuns;
    private final SentRunCheck sentRunCheck;
    private final RunOwners owners;
    private final RunLookup lookup;

    public RequestCheck(Map<String, ?> request, RunSource runs, RunStore store, RunOwners owners, Moment moment) {
        Instant now = moment.now();
        this.runs = runs;
        this.owners = owners;
        this.matcher = new StageMatcher(request);
        StageLocks locks = new StageLocks(store);
        this.newRuns = new NewRuns(request, matcher, locks, owners, now);
        RunCheck runCheck = new RunCheck(request, newRuns, owners);
        this.lookup = new RunLookup(request, matcher, store, locks, runCheck);
        this.sentRunCheck = new SentRunCheck(matcher, store, runCheck, lookup, moment);
    }

    /*
     * Empty when the request does not belong to the flow. A result that can move a run on has its lock, and whoever
     * receives it has to save or release it.
     */
    public Optional<FlowResult> check(Flow flow) {
        if (!flow.enabled() || !flow.hasStarted()) {
            return Optional.empty();
        }
        FoundRun found = matcher.fitsAny(flow.matchers()) ? runs.find(flow.id()) : findWaitingRun(flow);
        if (found == null) {
            return Optional.empty();
        }
        // Before anything else, so that the time of the answer does not show whether there is a run.
        String unknown = owners.identifyCaller(flow);
        if (unknown != null) {
            return flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY
                    ? Optional.empty()
                    : Optional.of(FlowResult.unavailable(flow, unknown));
        }
        Problem problem = problemWith(flow, found);
        if (problem == null) {
            return sentRunCheck.check(flow, found);
        }
        return lookup.isNeeded(flow, found)
                ? lookup.check(flow, found.isNothingSent())
                : newRuns.startOr(flow, problem);
    }

    /*
     * The run when only the version that waits here has this stage. It has started elsewhere when there is a run of it,
     * so the request counts. Without such a run, the version changes nothing yet, and its matchers are not even
     * evaluated. Their method and path are compared first, so that other requests do not notice when their cookies cannot
     * be read.
     */
    private @Nullable FoundRun findWaitingRun(Flow flow) {
        if (!matcher.canFitAny(flow.waitingMatchers())) {
            return null;
        }
        FoundRun found = runs.find(flow.id());
        UUID versionId = found.flowVersionId();
        return versionId != null && flow.isWaiting(versionId) && matcher.fitsAny(flow.waitingMatchers()) ? found : null;
    }

    private @Nullable Problem problemWith(Flow flow, FoundRun found) {
        if (found.problem() != null) {
            return new Problem(Rule.RUN, found.problem());
        }
        // A run in the store is checked when it is read.
        return found.run() == null ? null : owners.problemWith(flow, found.run(), false);
    }
}
