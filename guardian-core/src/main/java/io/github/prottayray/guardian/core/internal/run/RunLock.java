package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

// Belongs to one request until it is saved or released. RunStore says what it guarantees.
public interface RunLock {

    String runId();

    // Null when the run is not in the store yet.
    @Nullable Run run();

    // The time of the store, so that the clocks of the instances do not matter.
    Instant now();

    /*
     * Saves what a stage did, and ends the lock. Everything changes at once or nothing does.
     *
     * Only the request that still has the lock can save. Otherwise this fails with Verdict.UNAVAILABLE, and nothing of
     * it counts, also when the store lost its data in the meantime. When the store saved the run but its answer got
     * lost, trying again must not count twice or fail.
     *
     * The handler has done its work already. So a store does everything to save it, also when it refuses other requests
     * because it failed before, or has little room.
     *
     * next: the run after the stage, null when it has ended. The store keeps it, or forgets it when it moves to the
     *     client. A run that the client sent can end here too, and then the store only remembers that
     * olderStatesCanReturn: whether the flow can move a run from the client to the store. Then RunStore.enter has to
     *     refuse all older states for as long as a client could use one, also after the end of the run
     * index: by which values lookups find the run
     */
    void save(@Nullable Run next, boolean olderStatesCanReturn, IndexChange index) throws RunLockException;

    // Ends the lock and leaves the run as it was. Has no effect after saving. Never waits and never fails.
    void release();
}
