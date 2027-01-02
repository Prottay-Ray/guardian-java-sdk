package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

// Moves the runs of one request on after the handler succeeded.
final class RunMoves {

    private static final Logger LOG = LoggerFactory.getLogger(RunMoves.class);
    private static final int FIRST_FAILED_STATUS = 400;

    private final IncomingRequest request;
    private final RunStorage storage;
    private final Clock clock;
    private final DecisionListener listener;
    private final LimitedLog log;
    private final Defects defects;
    private List<RunContext> movedOn = List.of();

    RunMoves(IncomingRequest request, RunStorage storage, Clock clock, Reports reports) {
        this.request = request;
        this.storage = storage;
        this.clock = clock;
        this.listener = reports.listener();
        this.log = reports.log();
        this.defects = new Defects(LOG, log);
    }

    // Returns the cookies to set or to remove.
    List<CookieChange> moveOn(List<RunContext> runs, int status, Map<String, ?> response) {
        Map<RunContext, Optional<CookieChange>> done = new LinkedHashMap<>();
        for (RunContext run : runs) {
            move(run, status, response).ifPresent(change -> done.put(run, change));
        }
        movedOn = List.copyOf(done.keySet());
        return fitCookies(done);
    }

    // Empty when the run stays where it was. Otherwise it has the cookie to change, if any.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private Optional<Optional<CookieChange>> move(RunContext run, int status, Map<String, ?> response) {
        try {
            Rule failed = findProblem(run, status, response);
            if (failed == null) {
                return Optional.of(storage.moveOn(run.flowId(), run.execution(), run.values(), clock, log));
            }
            listener.handled(run.flow(), run.execution(), failed);
        } catch (RunLockException exception) {
            log.write(
                    LOG,
                    Level.ERROR,
                    "The run could not be saved after " + run.name() + ": " + exception.getMessage()
                            + ". The user got the response of the application, and the run is still where it was"
                            + " before");
            listener.unsaved(run.flow(), run.execution());
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            reportUnsaved(run, defect);
        }
        return Optional.empty();
    }

    void reportUnsent(Throwable defect) {
        movedOn.forEach(run -> reportUnsaved(run, defect));
    }

    // The handler has done its work, so a defect in Guardian must not replace the response of the application.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private List<CookieChange> fitCookies(Map<RunContext, Optional<CookieChange>> done) {
        try {
            List<CookieChange> wanted =
                    done.values().stream().flatMap(Optional::stream).toList();
            List<CookieChange> changes = storage.cookies().fit(request.cookies(), wanted, log);
            done.forEach((run, change) -> {
                if (change.isEmpty() || changes.contains(change.get())) {
                    listener.handled(run.flow(), run.execution(), null);
                } else {
                    // The cookie was too large, so the browser does not get it.
                    listener.unsaved(run.flow(), run.execution());
                }
            });
            return changes;
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            done.keySet().forEach(run -> reportUnsaved(run, defect));
            return List.of();
        }
    }

    private void reportUnsaved(RunContext run, Throwable defect) {
        defects.write(
                "The run could not be saved after " + run.name() + ", so the user has to start the flow again", defect);
        listener.unsaved(run.flow(), run.execution());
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
