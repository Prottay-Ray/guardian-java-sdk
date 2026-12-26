package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** A request that was checked, from the decision until its runs move on. */
public final class GuardedRequest {

    private static final Logger LOG = LoggerFactory.getLogger(GuardedRequest.class);
    private static final int FIRST_FAILED_STATUS = 400;

    private final RequestDecision decision;
    private final IncomingRequest request;
    private final RunStorage storage;
    private final Clock clock;
    private final DecisionListener listener;
    private final LimitedLog log;
    private final RequestContext context;

    GuardedRequest(
            RequestDecision decision, IncomingRequest request, RunStorage storage, Clock clock, Reports reports) {
        this.decision = decision;
        this.request = request;
        this.storage = storage;
        this.clock = clock;
        this.listener = reports.listener();
        this.log = reports.log();
        this.context = new RequestContext(
                decision.executions().stream()
                        .map(result -> new RunContext(
                                result.flow(),
                                Objects.requireNonNull(result.execution()),
                                storage.contextSize(),
                                clock,
                                log))
                        .toList(),
                log);
        decision.results().stream()
                .filter(result -> result.verdict() == Verdict.ALLOWED)
                .forEach(listener::allowed);
        decision.problems().forEach(listener::refused);
        if (decision.blockedWith().isPresent()) {
            releaseLocks();
        }
        context.runs().stream()
                .map(run -> run.execution().stage().validator().responseValidator())
                .filter(Objects::nonNull)
                .forEach(check -> check.readBodyNow(request.values()));
    }

    private void releaseLocks() {
        decision.results().stream()
                .map(FlowResult::lock)
                .filter(Objects::nonNull)
                .forEach(RunLock::release);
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
        Map<RunContext, Optional<CookieChange>> done = new LinkedHashMap<>();
        for (RunContext run : context.runs()) {
            try {
                Rule failed = findProblem(run, status, response);
                if (failed == null) {
                    done.put(run, storage.moveOn(run.flowId(), run.execution(), run.values(), clock, log));
                } else {
                    listener.handled(run.flow(), run.execution().stage(), failed);
                }
            } catch (RunLockException exception) {
                log.write(
                        LOG,
                        Level.ERROR,
                        "The run could not be saved after " + run.name() + ": " + exception.getMessage()
                                + ". The user got the response of the application, and the run is still where it was"
                                + " before");
                listener.unsaved(run.flow(), run.execution().stage());
            } catch (RuntimeException exception) {
                reportUnsaved(run, exception);
            }
            run.execution().release();
        }
        return fitCookies(done);
    }

    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private List<CookieChange> fitCookies(Map<RunContext, Optional<CookieChange>> done) {
        try {
            List<CookieChange> wanted =
                    done.values().stream().flatMap(Optional::stream).toList();
            List<CookieChange> changes = storage.cookies().fit(request.cookies(), wanted, log);
            done.forEach((run, change) -> {
                if (change.isEmpty() || changes.contains(change.get())) {
                    listener.handled(run.flow(), run.execution().stage(), null);
                } else {
                    // The cookie was too large, so the browser does not get it.
                    listener.unsaved(run.flow(), run.execution().stage());
                }
            });
            return changes;
        } catch (RuntimeException exception) {
            done.keySet().forEach(run -> reportUnsaved(run, exception));
            return List.of();
        }
    }

    /** Leaves all runs where they are, because the handler failed. Has no effect after {@link #complete}. */
    public void abandon() {
        if (context.close()) {
            context.runs()
                    .forEach(run -> listener.handled(run.flow(), run.execution().stage(), Rule.RESPONSE_STATUS));
        }
        context.runs().forEach(run -> run.execution().release());
    }

    private void reportUnsaved(RunContext run, RuntimeException exception) {
        log.writeDefect(
                LOG,
                "The run could not be saved after " + run.name() + ", so the user has to start the flow again",
                exception);
        listener.unsaved(run.flow(), run.execution().stage());
    }

    private @Nullable Rule findProblem(RunContext run, int status, Map<String, ?> response) {
        Expression validator = run.execution().stage().validator().responseValidator();
        if (validator == null) {
            return status < FIRST_FAILED_STATUS ? null : Rule.RESPONSE_STATUS;
        }
        try {
            Object result = validator.evaluate(
                    Map.of("request", request.values(), "response", response, "context", run.values()));
            return Boolean.TRUE.equals(result) ? null : Rule.RESPONSE_CHECK;
        } catch (ExpressionException exception) {
            log.write(
                    LOG,
                    Level.WARN,
                    "The response check failed, so " + run.name() + " does not count as done. "
                            + exception.getMessage());
            return Rule.RESPONSE_CHECK;
        }
    }
}
