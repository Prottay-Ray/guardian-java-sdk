package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Problem;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.spring.RefusalReason;
import java.util.Map;

/** Says in the words of the public API why a flow refused a request. */
public final class RefusalReasons {

    private static final Map<Rule, RefusalReason> BY_RULE = Map.of(
            Rule.RUN, RefusalReason.NO_RUN,
            Rule.OWNER, RefusalReason.OWNER,
            Rule.ORDER, RefusalReason.ORDER,
            Rule.REPETITION, RefusalReason.REPETITION,
            Rule.TOO_EARLY, RefusalReason.TOO_EARLY,
            Rule.TOO_LATE, RefusalReason.TOO_LATE,
            Rule.REQUEST_CHECK, RefusalReason.REQUEST_CHECK,
            Rule.MATCHER, RefusalReason.MATCHER,
            Rule.BUSY, RefusalReason.BUSY,
            Rule.UNAVAILABLE, RefusalReason.UNAVAILABLE);

    private RefusalReasons() {}

    /** The real reason, also for a lookup. The client must not see it. */
    public static RefusalReason of(FlowResult refused) {
        Problem problem = refused.problem();
        if (problem == null) {
            return RefusalReason.UNAVAILABLE;
        }
        if (refused.verdict() == Verdict.BODY_TOO_LARGE) {
            return RefusalReason.BODY_TOO_LARGE;
        }
        return BY_RULE.getOrDefault(problem.rule(), RefusalReason.UNAVAILABLE);
    }
}
