package io.github.prottayray.guardian.core.internal.request;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The context of all runs of one request.
 *
 * <p>Flows that are not enforced never cause an exception, because they must not change what the application does.
 */
public final class RequestContext {

    private static final Logger LOG = LoggerFactory.getLogger(RequestContext.class);

    private final List<RunContext> runs;
    private boolean closed;

    RequestContext(List<RunContext> runs) {
        this.runs = List.copyOf(runs);
    }

    public List<RunContext> runs() {
        return runs;
    }

    /** Stores a value in every run, or in no enforced one when it does not fit into one of them. */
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
                LOG.error("A value was left out of a flow that is not enforced. {}", exception.getMessage());
            }
        }
        changes.forEach(RunContext::replace);
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException(
                    "The response is already on its way, so nothing can be stored in the flow any"
                            + " more. Store values before writing a large response");
        }
    }

    /** From now on, no value can be stored. Returns false when this was so already. */
    boolean close() {
        boolean wasOpen = !closed;
        closed = true;
        return wasOpen;
    }

    /**
     * Returns a value on which all runs agree. Enforced flows decide when there are some that have it.
     *
     * @throws IllegalStateException when enforced flows have different values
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
            LOG.error(problem);
            return Optional.empty();
        }
        return owners.stream().findFirst().flatMap(run -> run.get(key, type));
    }
}
