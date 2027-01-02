package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.run.IndexChange;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.core.internal.seal.RunSeal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

final class LockedRun implements RunLock {

    static final Duration DURATION = Duration.ofSeconds(30);

    private final PausingScripts scripts;
    private final LockRenewal renewal;
    private final RunSeal seal;
    private final RunKeys keys;
    private final IndexKeys indexKeys;
    private final String owner = Run.newId();
    private final AtomicBoolean ended = new AtomicBoolean();

    private @Nullable Run sentRun;
    private @Nullable Run redisRun;
    private String revision = "";
    private Instant beganAt = Instant.EPOCH;
    private long beganAtNanos;

    LockedRun(PausingScripts scripts, LockRenewal renewal, RunSeal seal, RunKeys keys, IndexKeys indexKeys) {
        this.scripts = scripts;
        this.renewal = renewal;
        this.seal = seal;
        this.keys = keys;
        this.indexKeys = indexKeys;
    }

    List<String> begin(List<String> how) throws RunLockException {
        List<String> arguments = new ArrayList<>(List.of(owner, Long.toString(DURATION.toMillis())));
        arguments.addAll(how);
        boolean isAnswered = false;
        try {
            List<String> answer = scripts.run(RunScripts.LOCK, keys.all(), arguments);
            if (RunScripts.OK.equals(answer.get(0))) {
                beganAt = Instant.ofEpochMilli(Long.parseLong(answer.get(1)));
                beganAtNanos = scripts.nanoTime();
                renewal.add(this);
            }
            isAnswered = true;
            return answer;
        } catch (RedisException exception) {
            throw new RunLockException(Verdict.UNAVAILABLE, "Redis " + exception.getMessage(), exception);
        } finally {
            if (!isAnswered) {
                // Redis may have the lock all the same, also after a defect.
                release();
            }
        }
    }

    void comesFromClient(Run run) {
        sentRun = run;
    }

    void comesFromRedis(Run run, String itsRevision) {
        redisRun = run;
        revision = itsRevision;
    }

    @Override
    public String runId() {
        return keys.runId();
    }

    @Override
    public @Nullable Run run() {
        return redisRun;
    }

    @Override
    public Instant now() {
        return beganAt.plusNanos(scripts.nanoTime() - beganAtNanos);
    }

    @Override
    public void save(@Nullable Run next, boolean olderStatesCanReturn, IndexChange index) throws RunLockException {
        List<String> arguments = new ArrayList<>(List.of(owner));
        arguments.addAll(new RunChange(sentRun, revision, next, olderStatesCanReturn)
                .arguments(run -> seal.seal(keys.flowId(), run)));
        List<String> removed = index.before().stream()
                .flatMap(group -> indexKeys.all(index.flowVersionId(), group).stream())
                .toList();
        arguments.addAll(List.of(keys.runId(), Integer.toString(removed.size())));
        List<String> names = new ArrayList<>(keys.all());
        names.addAll(removed);
        index.after().forEach(group -> names.add(indexKeys.active(index.flowVersionId(), group)));
        try {
            if (!RunScripts.OK.equals(
                    scripts.runTwice(RunScripts.SAVE, names, arguments).get(0))) {
                throw new RunLockException(
                        Verdict.UNAVAILABLE, "the lock of the run was lost, or Redis lost data while the handler ran");
            }
            end();
        } catch (RedisException exception) {
            throw new RunLockException(Verdict.UNAVAILABLE, "Redis " + exception.getMessage(), exception);
        }
    }

    void renew() {
        scripts.send(RunScripts.RENEW, keys.all(), List.of(owner, Long.toString(DURATION.toMillis())));
    }

    @Override
    public void release() {
        if (end()) {
            scripts.sendOnce(RunScripts.RELEASE, keys.all(), List.of(owner));
        }
    }

    private boolean end() {
        renewal.remove(this);
        return ended.compareAndSet(false, true);
    }

    boolean isOlderThan(Duration age) {
        return scripts.nanoTime() - beganAtNanos > age.toNanos();
    }
}
