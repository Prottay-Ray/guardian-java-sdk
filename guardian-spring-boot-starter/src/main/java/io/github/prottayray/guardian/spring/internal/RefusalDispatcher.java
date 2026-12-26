package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.spring.FlowRefusal;
import io.github.prottayray.guardian.spring.FlowRefusalListener;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Tells the application about refused requests, in a thread of its own. No request waits for it. */
public final class RefusalDispatcher implements DecisionListener, AutoCloseable {

    static final int LONGEST_QUEUE = 1_000;

    private static final Logger LOG = LoggerFactory.getLogger(RefusalDispatcher.class);

    private final List<FlowRefusalListener> listeners;
    private final AtomicLong dropped = new AtomicLong();
    private final OncePerMinute dropWarning = new OncePerMinute();
    private final OncePerMinute failureWarning = new OncePerMinute();
    // Starts its thread with the first refusal.
    private final ThreadPoolExecutor executor;

    public RefusalDispatcher(List<FlowRefusalListener> listeners) {
        this.listeners = List.copyOf(listeners);
        this.executor = new ThreadPoolExecutor(
                1,
                1,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(LONGEST_QUEUE),
                task -> {
                    Thread thread = new Thread(task, "guardian-refusals");
                    thread.setDaemon(true);
                    return thread;
                },
                (task, full) -> drop());
    }

    public boolean hasListeners() {
        return !listeners.isEmpty();
    }

    /** How many refusals the listeners did not hear about, because they were too slow. */
    public long dropped() {
        return dropped.get();
    }

    @Override
    public void refused(FlowResult result) {
        if (listeners.isEmpty()) {
            return;
        }
        NamedStage stage = result.stage();
        FlowRefusal refusal = new Refusal(
                result.flow().id(),
                result.flow().name(),
                stage == null ? null : stage.name(),
                RefusalReasons.of(result),
                result.isEnforced(),
                Instant.now());
        executor.execute(() -> listeners.forEach(listener -> tell(listener, refusal)));
    }

    // One listener must not keep the others from hearing it.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void tell(FlowRefusalListener listener, FlowRefusal refusal) {
        try {
            listener.onRefusal(refusal);
        } catch (RuntimeException exception) {
            if (failureWarning.isDue()) {
                LOG.warn(
                        "The FlowRefusalListener {} failed. This is logged once a minute at most",
                        listener.getClass().getName(),
                        exception);
            }
        }
    }

    private void drop() {
        dropped.incrementAndGet();
        if (!executor.isShutdown() && dropWarning.isDue()) {
            LOG.warn(
                    "The FlowRefusalListeners are too slow: {} refused requests are waiting for them, and they do not"
                            + " hear about more. Let them pass their work on to another thread, or do less. This is"
                            + " logged once a minute at most",
                    LONGEST_QUEUE);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
