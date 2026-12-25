package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Checks one request against flows. */
public final class RequestCheck {

    private final Map<String, ?> request;
    private final RunSource runs;
    private final StageMatcher matcher;
    private final NewRuns newRuns;
    private final CookieCheck cookieCheck;
    private final RunLookup lookup;

    /**
     * Prepares the check.
     *
     * @param request what expressions read as {@code request}
     * @param runs finds the runs in the cookies
     * @param store locks and reads the runs in Redis
     * @param now the time of this instance. For a run in Redis, the time of Redis counts instead
     */
    public RequestCheck(Map<String, ?> request, RunSource runs, RunStore store, Instant now) {
        this.request = request;
        this.runs = runs;
        this.matcher = new StageMatcher(request);
        StageLocks locks = new StageLocks(store);
        this.newRuns = new NewRuns(request, matcher, locks, now);
        RunCheck runCheck = new RunCheck(request, newRuns);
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
        FoundRun found = runs.find(flow.id());
        if (found.problem() == null) {
            return cookieCheck.check(flow, found);
        }
        return lookup.isNeeded(flow, found.isCookieMissing())
                ? lookup.check(flow, found.isCookieMissing())
                : newRuns.startOr(flow, found.problem() + (found.isCookieMissing() ? crossSiteHint() : ""));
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
