package io.github.prottayray.guardian.core.internal.expression;

import java.util.concurrent.atomic.AtomicBoolean;

// For the report to guardian-server. Nobody waits for it.
public final class MatchMemory {

    private final AtomicBoolean hasMatched = new AtomicBoolean();

    public void remember() {
        // Reading is much faster than writing when many threads do it.
        if (!hasMatched.get()) {
            hasMatched.set(true);
        }
    }

    // Whether it was true since the last call.
    public boolean take() {
        return hasMatched.getAndSet(false);
    }
}
