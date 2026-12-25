package io.github.prottayray.guardian.spring.internal;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/** Keeps a problem that happens again and again from filling the log. */
final class OncePerMinute {

    private static final long MINUTE = Duration.ofMinutes(1).toNanos();

    private final AtomicLong next = new AtomicLong(System.nanoTime());

    /** Whether nobody asked successfully during the last minute. */
    boolean isDue() {
        long now = System.nanoTime();
        long end = next.get();
        return now - end >= 0 && next.compareAndSet(end, now + MINUTE);
    }
}
