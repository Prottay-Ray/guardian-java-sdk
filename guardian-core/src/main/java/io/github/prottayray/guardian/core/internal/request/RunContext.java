package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** The context of one run while the handler works with it. */
public final class RunContext {

    private static final Logger LOG = LoggerFactory.getLogger(RunContext.class);

    private final Flow flow;
    private final ContextSize size;
    private final Clock clock;
    private final LimitedLog log;
    private StageExecution execution;
    private Map<String, Object> values;

    RunContext(Flow flow, StageExecution execution, ContextSize size, Clock clock, LimitedLog log) {
        this.flow = flow;
        this.execution = execution;
        this.size = size;
        this.clock = clock;
        this.log = log;
        this.values = execution.context();
    }

    Flow flow() {
        return flow;
    }

    public long flowId() {
        return flow.id();
    }

    public String flowName() {
        return flow.name();
    }

    /** When it does not enforce its flow, it never throws an exception. */
    public <T> Optional<T> get(String key, Class<T> type) {
        Object value = values.get(key);
        try {
            return value == null ? Optional.empty() : Optional.of(ContextValues.toType(key, value, type));
        } catch (IllegalArgumentException exception) {
            if (isEnforced()) {
                throw exception;
            }
            log.write(LOG, Level.ERROR, name() + ", which is not enforced: " + exception.getMessage());
            return Optional.empty();
        }
    }

    StageExecution execution() {
        return execution;
    }

    /** Ends the lock of the run, if it has one and nothing was saved. */
    void release() {
        RunLock lock = execution.lock();
        if (lock != null) {
            lock.release();
        }
    }

    boolean isEnforced() {
        return flow.enforcementMode() == EnforcementMode.ENFORCE;
    }

    Map<String, Object> values() {
        return values;
    }

    /**
     * Returns the values together with a new one, without changing anything yet.
     *
     * @throws IllegalArgumentException when the new value is not allowed or does not fit
     */
    Map<String, Object> with(String key, Object value) {
        if (!execution.version().contextPropagationEnabled()) {
            return values;
        }
        Map<String, Object> changed = new LinkedHashMap<>(values);
        changed.put(key, ContextValues.toStored(key, value));
        if (execution.keepsContext()) {
            execution.succeed(changed, clock.instant()).ifPresent(next -> size.requireFits(flow.id(), next, name()));
        }
        return changed;
    }

    /**
     * Remembers that a value is missing. In {@code ENFORCE} the handler would have failed, so the run must not go on
     * there with an older value, such as an earlier price.
     */
    void leaveOut() {
        execution = execution.deviating();
    }

    void replace(Map<String, Object> newValues) {
        values = newValues;
    }

    /** The stage and the flow, for messages. */
    String name() {
        Stage stage = execution.stage();
        return "stage \"" + stage.name() + "\" (" + stage.id() + ") of flow \"" + flow.name() + "\" (" + flow.id()
                + ")";
    }
}
