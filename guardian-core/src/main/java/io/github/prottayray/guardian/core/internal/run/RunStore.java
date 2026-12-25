package io.github.prottayray.guardian.core.internal.run;

/**
 * Keeps runs in Redis. Each method locks a run for one request, and fails at once when another request has it. What is
 * locked must be saved or released.
 */
public interface RunStore {

    /** Locks a run that is about to start in Redis. */
    RunLock start(long flowId) throws RunLockException;

    /** Locks a run from a cookie that is about to move to Redis. Decision 27 says when it may. */
    RunLock enter(long flowId, Run run) throws RunLockException;

    /** Locks a run in Redis and reads it. */
    RunLock open(long flowId, RunReference reference) throws RunLockException;
}
