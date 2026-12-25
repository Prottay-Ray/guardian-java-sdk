package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A run that belongs to one request until it is saved or released. */
public interface RunLock {

    String runId();

    /** The run as it is in Redis, null when it is not there yet. */
    @Nullable Run run();

    /** The time of Redis, so that the clocks of the instances do not matter. */
    Instant now();

    /**
     * Saves what a stage did, and ends the lock.
     *
     * @param next the run after the stage, null when it has ended. Redis keeps it, or forgets it when it moves to the
     *     cookie
     * @param cookiesCanReturn whether the flow can move a run from the cookie to Redis, so that old cookies matter
     * @param index by which values lookups find the run
     */
    void save(@Nullable Run next, boolean cookiesCanReturn, IndexChange index) throws RunLockException;

    /** Ends the lock and leaves the run as it was. Has no effect after saving. Never waits and never fails. */
    void release();
}
