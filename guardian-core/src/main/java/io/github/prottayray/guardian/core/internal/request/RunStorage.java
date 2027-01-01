package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class RunStorage {

    private final RunCookies cookies;
    private final RunStore store;
    private final ContextSize contextSize;

    RunStorage(RunCookies cookies, RunStore store, ContextSize contextSize) {
        this.cookies = cookies;
        this.store = store;
        this.contextSize = contextSize;
    }

    RunCookies cookies() {
        return cookies;
    }

    RunStore store() {
        return store;
    }

    ContextSize contextSize() {
        return contextSize;
    }

    // Returns what to do with the cookie, if anything. Redis comes first, because the cookie must never be ahead of it.
    Optional<CookieChange> moveOn(
            long flowId, StageExecution execution, Map<String, Object> context, Clock clock, LimitedLog log)
            throws RunLockException {
        Instant now = clock.instant();
        RunLock lock = execution.lock();
        @Nullable Run next = execution.succeed(context, lock == null ? now : lock.now()).orElse(null);
        if (lock != null) {
            lock.save(next, execution.version().usesBothStorages(), execution.indexChange(next, log));
        }
        // The browser of the user has its cookie already, and nobody else must get one.
        return execution.isLookedUp() ? Optional.empty() : Optional.of(changeCookie(flowId, execution, next, now));
    }

    private CookieChange changeCookie(long flowId, StageExecution execution, @Nullable Run next, Instant now) {
        if (next == null) {
            return cookies.remove(flowId);
        }
        return next.isServerSide()
                ? cookies.refer(flowId, next, now, execution.referenceEndsAt(next))
                : cookies.set(flowId, next, now);
    }
}
