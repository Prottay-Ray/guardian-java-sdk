package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A request that was checked, from the decision until its runs move on. */
public final class GuardedRequest {

    private static final Logger LOG = LoggerFactory.getLogger(GuardedRequest.class);
    private static final int FIRST_FAILED_STATUS = 400;

    private final RequestDecision decision;
    private final IncomingRequest request;
    private final RunStorage storage;
    private final Clock clock;
    private final DecisionListener listener;
    private final RequestContext context;

    GuardedRequest(
            RequestDecision decision,
            IncomingRequest request,
            RunStorage storage,
            Clock clock,
            DecisionListener listener) {
        this.decision = decision;
        this.request = request;
        this.storage = storage;
        this.clock = clock;
        this.listener = listener;
        this.context = new RequestContext(decision.executions().stream()
                .map(result -> new RunContext(
                        result.flow(),
                        Objects.requireNonNull(result.execution()),
                        result.isEnforced(),
                        storage.contextSize()))
                .toList());
        decision.problems().forEach(listener::refused);
        if (decision.blockedWith().isPresent()) {
            decision.results().stream()
                    .map(FlowResult::lock)
                    .filter(Objects::nonNull)
                    .forEach(RunLock::release);
        }
        context.runs().stream()
                .map(run -> run.execution().stage().validator().responseValidator())
                .filter(Objects::nonNull)
                .forEach(check -> check.readBodyNow(request.values()));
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
        List<CookieChange> changes = new ArrayList<>();
        for (RunContext run : context.runs()) {
            try {
                Rule failed = findProblem(run, status, response);
                if (failed == null) {
                    storage.moveOn(run.flowId(), run.execution(), run.values(), clock)
                            .ifPresent(changes::add);
                }
                listener.handled(run.flow(), run.execution().stage(), failed);
            } catch (RunLockException exception) {
                LOG.error(
                        "The run could not be saved after {}: {}. The user got the response of the application, and the"
                                + " run is still where it was before",
                        run.name(),
                        exception.getMessage());
            } catch (RuntimeException exception) {
                reportUnsaved(run, exception);
            }
            run.release();
        }
        try {
            return storage.cookies().fit(request.cookies(), changes);
        } catch (RuntimeException exception) {
            context.runs().forEach(run -> reportUnsaved(run, exception));
            return List.of();
        }
    }

    /** Leaves all runs where they are, because the handler failed. Has no effect after {@link #complete}. */
    public void abandon() {
        context.close();
        context.runs().forEach(RunContext::release);
    }

    private static void reportUnsaved(RunContext run, RuntimeException exception) {
        LOG.error(
                "The run could not be saved after {}, so the user has to start the flow again", run.name(), exception);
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
            LOG.warn("The response check failed, so {} does not count as done. {}", run.name(), exception.getMessage());
            return Rule.RESPONSE_CHECK;
        }
    }
}
