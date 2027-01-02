package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Moment;
import io.github.prottayray.guardian.core.internal.run.RequestCheck;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.RunOwners;
import io.github.prottayray.guardian.core.internal.run.RunSource;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Asks each flow about one request.
final class FlowChecks {

    private static final Logger LOG = LoggerFactory.getLogger(FlowChecks.class);

    private final RequestCheck check;
    private final TakenLocks locks;
    private final Defects defects;

    FlowChecks(IncomingRequest request, RunSource runs, RunStore store, Moment moment, LimitedLog log) {
        this.locks = new TakenLocks(store);
        this.check = new RequestCheck(request.values(), runs, locks, new RunOwners(request.caller(), log), moment);
        this.defects = new Defects(LOG, log);
    }

    // Only the results of flows to which the request belongs.
    List<FlowResult> check(Iterable<Flow> flows) {
        List<FlowResult> results = new ArrayList<>();
        for (Flow flow : flows) {
            check(flow).ifPresent(results::add);
        }
        return results;
    }

    // A defect in Guardian affects only the flow in which it happens, and blocks only when it is enforced.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private Optional<FlowResult> check(Flow flow) {
        locks.forget();
        try {
            return check.check(flow);
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            defects.write(
                    "Checking a request against flow \"" + flow.name() + "\" (ID " + flow.id() + ") failed", defect);
            defects.contain("The lock of a run stays until it ends by itself", locks::release);
            return flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY
                    ? Optional.empty()
                    : Optional.of(FlowResult.unavailable(flow, RequestDecision.DEFECT));
        }
    }
}
