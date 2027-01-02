package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/*
 * Remembers the locks that the check of a flow has taken, because after a defect there is no result that has them.
 * Without this, the run would stay locked for as long as the application renews the lock.
 */
final class TakenLocks implements RunStore {

    private final RunStore store;
    private final List<RunLock> locks = new ArrayList<>();

    TakenLocks(RunStore store) {
        this.store = store;
    }

    void forget() {
        locks.clear();
    }

    void release() {
        locks.forEach(RunLock::release);
    }

    private RunLock remember(RunLock lock) {
        locks.add(lock);
        return lock;
    }

    @Override
    public RunLock start(long flowId) throws RunLockException {
        return remember(store.start(flowId));
    }

    @Override
    public RunLock enter(long flowId, Run run) throws RunLockException {
        return remember(store.enter(flowId, run));
    }

    @Override
    public List<RunReference> find(Map<UUID, Set<ValueGroup>> wanted) throws RunLockException {
        return store.find(wanted);
    }

    @Override
    public RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException {
        return remember(store.open(flowId, reference, permission));
    }
}
