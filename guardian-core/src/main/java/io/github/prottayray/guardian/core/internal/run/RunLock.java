package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A run that belongs to one request until it is saved or released. {@link RunStore} says what it guarantees. */
public interface RunLock {

    String runId();

    /** The run as it is in the store, null when it is not there yet. */
    @Nullable Run run();

    /** The time of the store, so that the clocks of the instances do not matter. */
    Instant now();

    /**
     * Saves what a stage did, and ends the lock. Everything changes at once or nothing does.
     *
     * <p>Only the request that still has the lock can save. Otherwise this fails with {@link Verdict#UNAVAILABLE}, and
     * nothing of it counts, also when the store lost its data in the meantime. When the store saved the run but its
     * answer got lost, trying again must not count twice or fail.
     *
     * <p>The handler has done its work already. So a store does everything to save it, also when it refuses other requests
     * because it failed before, or has little room.
     *
     * @param next the run after the stage, null when it has ended. The store keeps it, or forgets it when it moves to the
     *     client. A run that the client sent can end here too, and then the store only remembers that
     * @param olderStatesCanReturn whether the flow can move a run from the client to the store. Then {@link
     *     RunStore#enter} has to refuse all older states for as long as a client could use one, also after the end of the
     *     run
     * @param index by which values lookups find the run
     */
    void save(@Nullable Run next, boolean olderStatesCanReturn, IndexChange index) throws RunLockException;

    /** Ends the lock and leaves the run as it was. Has no effect after saving. Never waits and never fails. */
    void release();
}
