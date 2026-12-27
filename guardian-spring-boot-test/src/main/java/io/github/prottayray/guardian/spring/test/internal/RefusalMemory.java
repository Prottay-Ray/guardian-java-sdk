package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import org.jspecify.annotations.Nullable;

/** Remembers for a user why a flow refused the request. Guardian calls it in the thread of the request. */
final class RefusalMemory implements DecisionListener {

    private final ThreadLocal<@Nullable SimulatedUser> sender = new ThreadLocal<>();

    void begin(SimulatedUser user) {
        sender.set(user);
    }

    void end() {
        sender.remove();
    }

    @Override
    public void refused(FlowResult result) {
        SimulatedUser user = sender.get();
        if (user != null && result.problem() != null) {
            String stage =
                    result.stage() == null ? "" : ", stage \"" + result.stage().name() + "\"";
            user.lastRequest()
                    .isRefused("flow \"" + result.flow().name() + "\"" + stage + ": "
                            + result.problem().text());
        }
    }

    @Override
    public void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {
        SimulatedUser user = sender.get();
        if (user != null && failed != null) {
            user.lastRequest()
                    .isRefused("stage \"" + execution.stage().name() + "\" was not done because of " + failed);
        }
    }
}
