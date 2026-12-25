package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.request.RequestContext;
import io.github.prottayray.guardian.core.internal.request.RunContext;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.FlowRun;
import java.util.List;
import java.util.Optional;

/** Finds the context of the request that the current thread handles. */
public final class CurrentFlowContext implements FlowContext {

    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();

    static void set(RequestContext context) {
        CURRENT.set(context);
    }

    static void clear() {
        CURRENT.remove();
    }

    @Override
    public void put(String key, Object value) {
        RequestContext context = CURRENT.get();
        if (context != null) {
            context.put(key, value);
        }
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> type) {
        RequestContext context = CURRENT.get();
        return context == null ? Optional.empty() : context.get(key, type);
    }

    @Override
    public List<FlowRun> runs() {
        RequestContext context = CURRENT.get();
        return context == null
                ? List.of()
                : context.runs().stream().<FlowRun>map(CurrentRun::new).toList();
    }

    private record CurrentRun(RunContext run) implements FlowRun {

        @Override
        public long flowId() {
            return run.flowId();
        }

        @Override
        public String flowName() {
            return run.flowName();
        }

        @Override
        public <T> Optional<T> get(String key, Class<T> type) {
            return run.get(key, type);
        }

        /** Without the context, which can contain private values. */
        @Override
        public String toString() {
            return "FlowRun[" + flowName() + "]";
        }
    }
}
