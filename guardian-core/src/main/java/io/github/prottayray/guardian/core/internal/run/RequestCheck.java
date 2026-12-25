package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks one request against flows. */
public final class RequestCheck {

    private final Map<String, ?> request;
    private final RunSource runs;
    private final StageMatcher matcher;
    private final NewRuns newRuns;
    private final CookieCheck cookieCheck;
    private final RunOwners owners;
    private final RunLookup lookup;

    /**
     * Prepares the check.
     *
     * @param request what expressions read as {@code request}
     * @param runs finds the runs in the cookies
     * @param store locks and reads the runs in Redis
     * @param owners knows who sent the request
     * @param now the time of this instance. For a run in Redis, the time of Redis counts instead
     */
    public RequestCheck(Map<String, ?> request, RunSource runs, RunStore store, RunOwners owners, Instant now) {
        this.request = request;
        this.runs = runs;
        this.owners = owners;
        this.matcher = new StageMatcher(request);
        StageLocks locks = new StageLocks(store);
        this.newRuns = new NewRuns(request, matcher, locks, owners, now);
        RunCheck runCheck = new RunCheck(request, newRuns, owners);
        this.lookup = new RunLookup(request, matcher, store, locks, runCheck);
        this.cookieCheck = new CookieCheck(matcher, store, locks, runCheck, lookup, now);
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
            return cookieCheck.check(flow, found);
        }
        return lookup.isNeeded(flow, found.isCookieMissing())
                ? lookup.check(flow, found.isCookieMissing())
                : newRuns.startOr(flow, problem);
    }

    private @Nullable Problem problemWith(Flow flow, FoundRun found) {
        if (found.problem() != null) {
            return new Problem(Rule.RUN, found.problem() + (found.isCookieMissing() ? crossSiteHint() : ""));
        }
        // A run in Redis is checked when it is read.
        return found.run() == null ? null : owners.problemWith(flow, found.run(), false);
    }

    // Browsers leave out the cookie when a payment page sends the user back with a POST.
    private String crossSiteHint() {
        Object origin = request.get("headers") instanceof Map<?, ?> headers ? headers.get("sec-fetch-site") : null;
        return "cross-site".equals(origin) && "POST".equals(request.get("method"))
                ? ". Another site sent this POST, and browsers leave out the cookie then. Answer it with a redirect"
                        + " (303) to a GET request, and make that one the stage, or let the stage find its run with a lookup"
                : "";
    }
}
