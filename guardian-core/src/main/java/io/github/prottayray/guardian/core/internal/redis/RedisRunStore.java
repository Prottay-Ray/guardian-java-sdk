package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.Problem;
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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

// The runs of one environment and audience in Redis. Everything in them is encrypted.
final class RedisRunStore implements RunStore {

    private static final int REVISION = 2;
    private static final int CONTENT = 3;

    private final PausingScripts scripts;
    private final LockRenewal renewal;
    private final RunSeal seal;
    private final String prefix;
    private final IndexKeys indexKeys;

    RedisRunStore(PausingScripts scripts, LockRenewal renewal, KeyRing keyRing, KeyScope scope) {
        this.scripts = scripts;
        this.renewal = renewal;
        this.seal = new RunSeal(keyRing, KeyPurpose.RUN, scope);
        String audience = scope.audienceId() == null ? "" : scope.audienceId();
        this.prefix = "guardian:" + scope.environmentId() + ":" + URLEncoder.encode(audience, StandardCharsets.UTF_8);
        this.indexKeys = new IndexKeys(keyRing, scope, prefix);
    }

    @Override
    public RunLock start(long flowId) throws RunLockException {
        LockedRun lock = newLock(flowId, Run.newId());
        requireLocked(lock.begin(List.of("")));
        return lock;
    }

    @Override
    public RunLock enter(long flowId, Run run) throws RunLockException {
        LockedRun lock = newLock(flowId, run.id());
        // The same tolerance as for reading what the client sent.
        long stayEndsAt = Objects.requireNonNull(run.clientStayEndsAt())
                .plus(Run.CLOCK_TOLERANCE)
                .toEpochMilli();
        requireLocked(lock.begin(List.of("enter", Long.toString(run.visit()), Long.toString(stayEndsAt))));
        lock.comesFromClient(run);
        return lock;
    }

    @Override
    public List<RunReference> find(Map<UUID, Set<ValueGroup>> wanted) throws RunLockException {
        List<String> names = new ArrayList<>();
        List<UUID> versions = new ArrayList<>();
        wanted.forEach((version, groups) -> groups.stream()
                .flatMap(group -> indexKeys.all(version, group).stream())
                .forEach(name -> {
                    names.add(name);
                    versions.add(version);
                }));
        try {
            List<String> answer = scripts.run(RunScripts.FIND, names, List.of());
            Set<RunReference> found = new LinkedHashSet<>();
            for (int index = 0; index < answer.size(); index += 2) {
                // Lua counts from 1.
                UUID version = versions.get(Integer.parseInt(answer.get(index)) - 1);
                found.add(new RunReference(answer.get(index + 1), version));
            }
            return List.copyOf(found);
        } catch (RedisException exception) {
            throw new RunLockException(Verdict.UNAVAILABLE, "Redis " + exception.getMessage(), exception);
        }
    }

    @Override
    public RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException {
        LockedRun lock = newLock(flowId, reference.runId());
        List<String> answer = lock.begin(List.of("open"));
        String content = RunScripts.BUSY.equals(answer.get(0)) ? answer.get(CONTENT) : "";
        if (!content.isEmpty()) {
            // Whoever cannot have the run must not learn that another request has it.
            read(flowId, content, permission);
        }
        requireLocked(answer);
        boolean isUsable = false;
        try {
            Run run = read(flowId, answer.get(CONTENT), permission);
            requireUsable(run, reference, lock);
            lock.comesFromRedis(run, answer.get(REVISION));
            isUsable = true;
            return lock;
        } finally {
            // Also after a defect.
            if (!isUsable) {
                lock.release();
            }
        }
    }

    private static void requireUsable(Run run, RunReference reference, RunLock lock) throws RunLockException {
        if (!run.id().equals(reference.runId()) || run.isExpired(lock.now())) {
            throw new RunLockException(Verdict.RUN_NOT_FOUND, "its run in Redis has expired");
        }
    }

    private Run read(long flowId, String content, Permission permission) throws RunLockException {
        Run run;
        try {
            run = decrypt(flowId, content);
        } catch (UnreadableRunException exception) {
            throw new RunLockException(Verdict.RUN_NOT_FOUND, "its run in Redis " + exception.getMessage(), exception);
        }
        Problem problem = permission.problemWith(run);
        if (problem != null) {
            throw new RunLockException(problem);
        }
        return run;
    }

    private Run decrypt(long flowId, String content) throws UnreadableRunException {
        Run run = seal.open(flowId, content).run();
        if (run == null) {
            throw new UnreadableRunException("is only a reference");
        }
        return run;
    }

    private LockedRun newLock(long flowId, String runId) {
        return new LockedRun(scripts, renewal, seal, new RunKeys(flowId, runId, prefix), indexKeys);
    }

    private static void requireLocked(List<String> answer) throws RunLockException {
        switch (answer.get(0)) {
            case RunScripts.OK -> {
                // The request has the run now.
            }
            case RunScripts.BUSY ->
                throw new RunLockException(Verdict.BUSY, "another request of the same run is being handled");
            case RunScripts.OUTDATED ->
                throw new RunLockException(
                        Verdict.RUN_OUTDATED,
                        "the client sent an older state of its run. The run has already moved on from there");
            default ->
                throw new RunLockException(
                        Verdict.RUN_NOT_FOUND, "its run has ended or expired, or Redis does not have it any more");
        }
    }
}
