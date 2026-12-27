package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Keeps the runs of one environment and audience with server-side storage. The rules of a flow know only this
 * interface and {@link RunLock}, not where the runs are.
 *
 * <p>Every store has to guarantee the following. {@code RunStoreContract} in the tests checks it, and every store has
 * to pass.
 *
 * <ul>
 *   <li><b>One request at a time.</b> Each method except {@link #find} locks the run for one request, across all
 *       instances of all services. A second request fails at once with {@link Verdict#BUSY} and never waits. Whoever
 *       gets a lock has to save or release it.
 *   <li><b>A lock lasts as long as the handler.</b> Until then, neither the run nor what is known about older states can
 *       expire. When the instance hangs or dies, the lock ends by itself within a minute, and another request can have
 *       the run.
 *   <li><b>A run moves on once.</b> See {@link RunLock#save}.
 *   <li><b>A run ends.</b> After {@link Run#expiresAt} and {@link Run#CLOCK_TOLERANCE}, or when it was saved without a
 *       next state, it is as if it had never been there. Whatever the store keeps goes away by itself.
 *   <li><b>Nobody can read it.</b> Runs and the values for lookups are encrypted or hashed with the keys of the
 *       deployment, and the run of one flow, environment or audience never appears in another.
 *   <li><b>A failure is quick.</b> A store that cannot answer fails with {@link Verdict#UNAVAILABLE} after a short time,
 *       and is not asked by every request while it keeps failing. After a failure to lock, nothing stays locked.
 * </ul>
 *
 * <p>A run that is not there, has expired or was lost has the verdict {@link Verdict#RUN_NOT_FOUND}.
 */
public interface RunStore {

    /** Locks a run that is about to start in the store. Its ID is new, and nobody can guess it. */
    RunLock start(long flowId) throws RunLockException;

    /**
     * Locks a run that the client sent and that is about to move to the store, or to end there. A client can send every state that it
     * ever had, so this fails with {@link Verdict#RUN_OUTDATED} when the run has moved on from this state, also after it
     * has ended. When its stay with the client is over, or the store has lost what it knew, nobody can be sure of that,
     * and it fails with {@link Verdict#RUN_NOT_FOUND}. Decision 27 has the reasons.
     *
     * @param run a run with {@link Run#clientStayEndsAt}
     */
    RunLock enter(long flowId, Run run) throws RunLockException;

    /**
     * Finds the runs that have at least one of these values. Writes nothing, and works while the runs are locked. A value
     * finds a run from the moment when the run was saved with it until it is saved without it or ends.
     *
     * @param wanted the values, by the version of the flow
     * @return not always all of them, but more than one when there is more than one
     */
    List<RunReference> find(Map<UUID, Set<ValueGroup>> wanted) throws RunLockException;

    /**
     * Locks a run in the store and reads it. When the request must not have the run, it is as if there was none, also
     * while another request has it.
     */
    RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException;

    /** Decides whether a request can have a run. */
    @FunctionalInterface
    interface Permission {

        /** Says why not, or null. */
        @Nullable Problem problemWith(Run run);
    }
}
