package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class DecisionListeners implements DecisionListener {

    private static final Logger LOG = LoggerFactory.getLogger(DecisionListeners.class);

    private final List<DecisionListener> listeners;
    private final AtomicBoolean reported = new AtomicBoolean();

    DecisionListeners(List<DecisionListener> listeners) {
        this.listeners = List.copyOf(listeners);
    }

    @Override
    public void allowed(FlowResult result) {
        tellAll(listener -> listener.allowed(result));
    }

    @Override
    public void refused(FlowResult result) {
        tellAll(listener -> listener.refused(result));
    }

    @Override
    public void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {
        tellAll(listener -> listener.handled(flow, execution, failed));
    }

    @Override
    public void unsaved(Flow flow, StageExecution execution) {
        tellAll(listener -> listener.unsaved(flow, execution));
    }

    @Override
    public void unchecked() {
        tellAll(DecisionListener::unchecked);
    }

    // For example when the application has a filter for metrics that fails.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void tellAll(Consumer<DecisionListener> message) {
        for (DecisionListener listener : listeners) {
            try {
                message.accept(listener);
            } catch (RuntimeException | LinkageError | StackOverflowError exception) {
                if (reported.compareAndSet(false, true)) {
                    LOG.error(
                            "Guardian cannot report everything that it decides, so its metrics can be incomplete."
                                    + " Requests are not affected. This is logged only once",
                            exception);
                }
            }
        }
    }
}
