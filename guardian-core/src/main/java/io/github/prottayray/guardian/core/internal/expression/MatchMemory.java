package io.github.prottayray.guardian.core.internal.expression;

import java.util.concurrent.atomic.AtomicBoolean;

/** Remembers whether a condition was true for a request, for the report to guardian-server. Nobody waits for it. */
public final class MatchMemory {

    private final AtomicBoolean hasMatched = new AtomicBoolean();

    /** It was true for a request. */
    public void remember() {
        // Reading is much faster than writing when many threads do it.
        if (!hasMatched.get()) {
            hasMatched.set(true);
        }
    }

    /** Whether it was true for a request since the last call. */
    public boolean take() {
        return hasMatched.getAndSet(false);
    }
}
