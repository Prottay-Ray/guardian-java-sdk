package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

// Flows that are not enforced never cause an exception, because they must not change what the application does.
public final class RequestContext {

    private static final Logger LOG = LoggerFactory.getLogger(RequestContext.class);

    private final List<RunContext> runs;
    private final LimitedLog log;
    private boolean closed;

    RequestContext(List<RunContext> runs, LimitedLog log) {
        this.runs = List.copyOf(runs);
        this.log = log;
    }

    public List<RunContext> runs() {
        return runs;
    }

    /*
     * Stores the value in no enforced run when it does not fit into one of them. A defect counts as a value that does
     * not fit: an enforced run must not go on without it.
     */
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public void put(String key, Object value) {
        Map<RunContext, Map<String, Object>> changes = new LinkedHashMap<>();
        for (RunContext run : runs) {
            try {
                requireOpen();
                changes.put(run, run.with(key, value));
            } catch (IllegalArgumentException | IllegalStateException exception) {
                if (run.isEnforced()) {
                    throw exception;
                }
                run.leaveOut();
                String text = "A value was left out of a flow that is not enforced. " + exception.getMessage();
                log.write(LOG, Level.ERROR, withoutNumbers(text), text);
            } catch (RuntimeException | LinkageError | StackOverflowError defect) {
                if (run.isEnforced()) {
                    throw defect;
                }
                run.leaveOut();
                log.writeDefect(LOG, "A value was left out of a flow that is not enforced", defect);
            }
        }
        changes.forEach(RunContext::replace);
    }

    // The size of a value is almost never the same.
    private static String withoutNumbers(String text) {
        return text.replaceAll("=\\d+", "=n").replaceAll("\\d+ (characters|bytes)", "n $1");
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException(
                    "The response is already on its way, so nothing can be stored in the flow any"
                            + " more. Store values before writing a large response");
        }
    }

    // Returns false when it was closed already.
    boolean close() {
        boolean wasOpen = !closed;
        closed = true;
        return wasOpen;
    }

    /*
     * Returns a value on which all runs agree. Enforced flows decide when some of them have it. Throws when they have
     * different values.
     */
    public <T> Optional<T> get(String key, Class<T> type) {
        return get(key, type, true).or(() -> get(key, type, false));
    }

    private <T> Optional<T> get(String key, Class<T> type, boolean enforced) {
        List<RunContext> owners = runs.stream()
                .filter(run -> run.isEnforced() == enforced && run.values().containsKey(key))
                .toList();
        long differentValues =
                owners.stream().map(run -> run.values().get(key)).distinct().count();
        if (differentValues > 1) {
            String problem = "The flows of this request have different values for \"" + key + "\": "
                    + owners.stream().map(RunContext::flowName).toList() + ". Read it from one of runs()";
            if (enforced) {
                throw new IllegalStateException(problem);
            }
            log.write(LOG, Level.ERROR, problem);
            return Optional.empty();
        }
        return owners.stream().findFirst().flatMap(run -> run.get(key, type));
    }
}
