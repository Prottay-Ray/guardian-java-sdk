package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.core.internal.seal.RunSeal;
import io.github.prottayray.guardian.core.internal.seal.UnreadableRunException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** The runs of one environment and audience in Redis. Everything in them is encrypted. */
final class RedisRunStore implements RunStore {

    private static final int REVISION = 2;
    private static final int CONTENT = 3;

    private final PausingScripts scripts;
    private final LockRenewal renewal;
    private final RunSeal seal;
    private final String prefix;

    RedisRunStore(PausingScripts scripts, LockRenewal renewal, KeyRing keyRing, KeyScope scope) {
        this.scripts = scripts;
        this.renewal = renewal;
        this.seal = new RunSeal(keyRing, KeyPurpose.RUN, scope);
        String audience = scope.audienceId() == null ? "" : scope.audienceId();
        this.prefix = "guardian:" + scope.environmentId() + ":" + URLEncoder.encode(audience, StandardCharsets.UTF_8);
    }

    @Override
    public RunLock start(long flowId) throws RunLockException {
        LockedRun lock = newLock(flowId, Run.newId());
        begin(lock, List.of(""));
        return lock;
    }

    @Override
    public RunLock enter(long flowId, Run run) throws RunLockException {
        LockedRun lock = newLock(flowId, run.id());
        // The same tolerance as for reading the cookie.
        long stayEndsAt = Objects.requireNonNull(run.cookieStayEndsAt())
                .plus(Run.CLOCK_TOLERANCE)
                .toEpochMilli();
        begin(lock, List.of("enter", Long.toString(run.visit()), Long.toString(stayEndsAt)));
        lock.comesFromCookie(run);
        return lock;
    }

    @Override
    public RunLock open(long flowId, RunReference reference) throws RunLockException {
        LockedRun lock = newLock(flowId, reference.runId());
        List<String> answer = begin(lock, List.of("open"));
        try {
            Run run = read(flowId, answer.get(CONTENT));
            if (run.id().equals(reference.runId()) && !run.isExpired(lock.now())) {
                lock.comesFromRedis(run, answer.get(REVISION));
                return lock;
            }
        } catch (UnreadableRunException exception) {
            lock.release();
            throw new RunLockException(Verdict.RUN_NOT_FOUND, "its run in Redis " + exception.getMessage(), exception);
        }
        lock.release();
        throw new RunLockException(Verdict.RUN_NOT_FOUND, "its run in Redis has expired");
    }

    private Run read(long flowId, String content) throws UnreadableRunException {
        FoundRun found = seal.open(flowId, content);
        if (found.run() == null) {
            throw new UnreadableRunException("is only a reference");
        }
        return found.run();
    }

    private LockedRun newLock(long flowId, String runId) {
        return new LockedRun(scripts, renewal, seal, new RunKeys(flowId, runId, prefix));
    }

    private List<String> begin(LockedRun lock, List<String> how) throws RunLockException {
        List<String> answer = lock.begin(how);
        switch (answer.get(0)) {
            case RunScripts.OK -> {
                return answer;
            }
            case RunScripts.BUSY ->
                throw new RunLockException(Verdict.BUSY, "another request of the same run is being handled");
            case RunScripts.OUTDATED ->
                throw new RunLockException(
                        Verdict.RUN_NOT_FOUND, "its cookie is an old one. The run has already moved on from there");
            default -> throw new RunLockException(Verdict.RUN_NOT_FOUND, "its run has ended or expired in Redis");
        }
    }
}
