package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// A request that was checked, from the decision until its runs move on.
public final class GuardedRequest {

    private static final Logger LOG = LoggerFactory.getLogger(GuardedRequest.class);

    private final IncomingRequest request;
    private final RunStorage storage;
    private final Clock clock;
    private final DecisionListener listener;
    private final LimitedLog log;
    private final Defects defects;
    private final RunMoves moves;
    private RequestDecision decision;
    private RequestContext context;

    GuardedRequest(
            RequestDecision decision, IncomingRequest request, RunStorage storage, Clock clock, Reports reports) {
        this.decision = decision;
        this.request = request;
        this.storage = storage;
        this.clock = clock;
        this.listener = reports.listener();
        this.log = reports.log();
        this.defects = new Defects(LOG, log);
        this.moves = new RunMoves(request, storage, clock, reports);
        this.context = new RequestContext(List.of(), log);
    }

    // Whoever calls this has to end the request with complete() or abandon(), unless it is blocked.
    void begin() {
        giveUpAfterDefect("A request of a flow could not be prepared", this::prepare);
    }

    private void prepare() {
        context = new RequestContext(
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

    /*
     * For what Guardian has to do before the handler. After a defect, an enforced flow blocks the request, and all
     * others let it pass without moving their runs on.
     */
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public void giveUpAfterDefect(String text, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            defects.write(text, defect);
            releaseLocks();
            context = new RequestContext(List.of(), log);
            decision = decision.afterDefect();
            defects.contain(
                    "A refused request could not be reported",
                    () -> decision.problems().forEach(listener::refused));
        }
    }

    // Each on its own, so that one that fails does not keep the others.
    private void releaseLocks() {
        decision.results().stream()
                .map(FlowResult::lock)
                .filter(Objects::nonNull)
                .forEach(lock -> defects.contain("The lock of a run stays until it ends by itself", lock::release));
    }

    public Optional<Verdict> blockedWith() {
        return decision.blockedWith();
    }

    // If not, nobody has to look at the response.
    public boolean canMoveRuns() {
        return !context.runs().isEmpty();
    }

    public RequestContext context() {
        return context;
    }

    /*
     * Moves the runs on after the handler succeeded, and returns the cookies to set or to remove. Never fails, because
     * the response of the application counts, and a defect in Guardian must not replace it.
     */
    public List<CookieChange> complete(int status, Map<String, ?> response) {
        context.close();
        List<CookieChange> changes = moves.moveOn(context.runs(), status, response);
        releaseLocks();
        return changes;
    }

    // For a defect that kept the cookies from the response. The user has those from before.
    public void reportUnsent(Throwable defect) {
        moves.reportUnsent(defect);
    }

    // The handler failed, so all runs stay where they are. Has no effect after complete().
    public void abandon() {
        if (context.close()) {
            context.runs().forEach(run -> listener.handled(run.flow(), run.execution(), Rule.RESPONSE_STATUS));
        }
        releaseLocks();
    }
}
