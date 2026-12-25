package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The two places for runs, in one environment and audience. */
record RunStorage(RunCookies cookies, RunStore store, ContextSize contextSize) {

    /**
     * Moves a run on, and returns what to do with its cookie. Redis comes first, because the cookie must never be ahead
     * of it.
     */
    CookieChange moveOn(long flowId, StageExecution execution, Map<String, Object> context, Clock clock)
            throws RunLockException {
        Instant now = clock.instant();
        RunLock lock = execution.lock();
        @Nullable Run next = execution.succeed(context, lock == null ? now : lock.now()).orElse(null);
        if (lock != null) {
            lock.save(next, execution.version().usesBothStorages());
        }
        if (next == null) {
            return cookies.remove(flowId);
        }
        return next.isInRedis()
                ? cookies.refer(
                        flowId, new RunReference(next.id(), next.flowVersionId()), now, execution.referenceEndsAt(next))
                : cookies.set(flowId, next, now);
    }
}
