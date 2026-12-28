package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/*
 * Keeps the runs of one environment and audience with server-side storage. The rules of a flow know only this interface
 * and RunLock, not where the runs are.
 *
 * Every store has to guarantee the following. RunStoreContract in the tests checks it, and every store has to pass.
 *
 * - One request at a time. Each method except find locks the run for one request, across all instances of all services.
 *   A second request fails at once with BUSY and never waits. Whoever gets a lock has to save or release it.
 * - A lock lasts as long as the handler. Until then, neither the run nor what is known about older states can expire.
 *   When the instance hangs or dies, the lock ends by itself within a minute, and another request can have the run.
 * - A run moves on once. See RunLock.save.
 * - A run ends. After expiresAt and CLOCK_TOLERANCE, or when it was saved without a next state, it is as if it had
 *   never been there. Whatever the store keeps goes away by itself.
 * - Nobody can read it. Runs and the values for lookups are encrypted or hashed with the keys of the deployment, and
 *   the run of one flow, environment or audience never appears in another.
 * - A failure is quick. A store that cannot answer fails with UNAVAILABLE after a short time, and is not asked by every
 *   request while it keeps failing. After a failure to lock, nothing stays locked.
 *
 * A run that is not there, has expired or was lost has the verdict RUN_NOT_FOUND.
 */
public interface RunStore {

    // The ID of the run is new, and nobody can guess it.
    RunLock start(long flowId) throws RunLockException;

    /*
     * Locks a run that the client sent and that is about to move to the store, or to end there. The run has to have
     * clientStayEndsAt.
     *
     * A client can send every state that it ever had, so this fails with RUN_OUTDATED when the run has moved on from
     * this state, also after it has ended. When its stay with the client is over, or the store has lost what it knew,
     * nobody can be sure of that, and it fails with RUN_NOT_FOUND. Decision 27 has the reasons.
     */
    RunLock enter(long flowId, Run run) throws RunLockException;

    /*
     * Finds the runs that have at least one of these values, which are by the version of the flow. Writes nothing, and
     * works while the runs are locked. A value finds a run from the moment when the run was saved with it until it is
     * saved without it or ends.
     *
     * Does not always return all of them, but more than one when there is more than one.
     */
    List<RunReference> find(Map<UUID, Set<ValueGroup>> wanted) throws RunLockException;

    /*
     * Locks a run in the store and reads it. When the request must not have the run, it is as if there was none, also
     * while another request has it.
     */
    RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException;

    @FunctionalInterface
    interface Permission {

        // Says why not, or null.
        @Nullable Problem problemWith(Run run);
    }
}
