package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Keeps runs in Redis. Each method except {@link #find} locks a run for one request, and fails at once when another request has it. What is
 * locked must be saved or released.
 */
public interface RunStore {

    /** Locks a run that is about to start in Redis. */
    RunLock start(long flowId) throws RunLockException;

    /** Locks a run from a cookie that is about to move to Redis. Decision 27 says when it may. */
    RunLock enter(long flowId, Run run) throws RunLockException;

    /**
     * Finds the runs that have at least one of these values. Writes nothing.
     *
     * @param wanted the values, by the version of the flow
     * @return not always all of them, but more than one when there is more than one
     */
    List<RunReference> find(Map<Long, Set<ValueGroup>> wanted) throws RunLockException;

    /**
     * Locks a run in Redis and reads it. When the request must not have the run, it is as if there was none, also while
     * another request has it.
     */
    RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException;

    /** Decides whether a request can have a run. */
    @FunctionalInterface
    interface Permission {

        /** Says why not, or null. */
        @Nullable Problem problemWith(Run run);
    }
}
