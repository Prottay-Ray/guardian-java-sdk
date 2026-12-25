package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A request that was checked, from the decision until its runs move on. */
public final class GuardedRequest {

    private static final Logger LOG = LoggerFactory.getLogger(GuardedRequest.class);
    private static final int FIRST_FAILED_STATUS = 400;

    private final RequestDecision decision;
    private final IncomingRequest request;
    private final RunCookies cookies;
    private final Clock clock;
    private final RequestContext context;

    GuardedRequest(RequestDecision decision, IncomingRequest request, RunCookies cookies, Clock clock) {
        this.decision = decision;
        this.request = request;
        this.cookies = cookies;
        this.clock = clock;
        this.context = new RequestContext(decision.executions().stream()
                .map(result -> new RunContext(
                        result.flow(), Objects.requireNonNull(result.execution()), result.isEnforced(), cookies))
                .toList());
        decision.problems().forEach(this::report);
    }

    /** Why the request must not reach the application, or empty. */
    public Optional<Verdict> blockedWith() {
        return decision.blockedWith();
    }

    /** Whether the response can move a run on. If not, nobody has to look at it. */
    public boolean canMoveRuns() {
        return !context.runs().isEmpty();
    }

    public RequestContext context() {
        return context;
    }

    // Names and IDs only, because the path and all values can be private.
    private void report(FlowResult result) {
        Stage stage = result.stage();
        LOG.info(
                "Flow \"{}\" ({}) {} a request for {}: {}",
                result.flow().name(),
                result.flow().id(),
                result.isEnforced() ? "blocked" : "would block",
                stage == null ? "one of its stages" : "stage \"" + stage.name() + "\" (" + stage.id() + ")",
                result.problem());
        if (result.verdict() == Verdict.RUN_NOT_FOUND && comesFromAnotherSite()) {
            LOG.info("The browser sent this request from another site, and leaves out the cookies of Guardian then."
                    + " Accept it at an address that is no stage, and redirect with status 303 to the stage");
        }
    }

    private boolean comesFromAnotherSite() {
        return request.values().get("headers") instanceof Map<?, ?> headers
                && "cross-site".equals(headers.get("sec-fetch-site"))
                && !"GET".equals(request.values().get("method"));
    }

    /**
     * Moves the runs on after the handler succeeded. Never fails, because the response of the application counts.
     *
     * @param status status of the response
     * @param response what expressions read as {@code response}
     * @return the cookies to set or to remove
     */
    // A defect in Guardian must not replace the response of an application that has done its work.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public List<CookieChange> complete(int status, Map<String, ?> response) {
        context.close();
        List<CookieChange> changes = new ArrayList<>();
        for (RunContext run : context.runs()) {
            try {
                if (isDone(run, status, response)) {
                    changes.add(moveOn(run));
                }
            } catch (RuntimeException exception) {
                reportUnsaved(run, exception);
            }
        }
        try {
            return cookies.fit(request.cookies(), changes);
        } catch (RuntimeException exception) {
            context.runs().forEach(run -> reportUnsaved(run, exception));
            return List.of();
        }
    }

    private static void reportUnsaved(RunContext run, RuntimeException exception) {
        LOG.error(
                "The run could not be saved after {}, so the user has to start the flow again", run.name(), exception);
    }

    private boolean isDone(RunContext run, int status, Map<String, ?> response) {
        Expression validator = run.execution().stage().validator().responseValidator();
        if (validator == null) {
            return status < FIRST_FAILED_STATUS;
        }
        try {
            return Boolean.TRUE.equals(validator.evaluate(
                    Map.of("request", request.values(), "response", response, "context", run.values())));
        } catch (ExpressionException exception) {
            LOG.warn("The response check failed, so {} does not count as done. {}", run.name(), exception.getMessage());
            return false;
        }
    }

    private CookieChange moveOn(RunContext run) {
        Instant now = clock.instant();
        Optional<Run> next = run.execution().succeed(run.values(), now);
        return next.map(state -> cookies.set(run.flowId(), state, now)).orElseGet(() -> cookies.remove(run.flowId()));
    }
}
