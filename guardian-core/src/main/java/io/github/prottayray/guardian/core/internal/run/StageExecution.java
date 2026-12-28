package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/*
 * before: the run so far, null when this stage starts one
 * lock: the lock of the run, null when it is not in the store before or after the stage
 * owner: to whom the run belongs after the stage, null for nobody
 * deviates: whether the request breaks a rule that is not enforced, or is not checked at all
 * isLookedUp: whether a lookup found the run. Then nobody knows who sent the request, so the client gets nothing
 */
public record StageExecution(
        FlowVersion version,
        Stage stage,
        @Nullable Run before,
        @Nullable RunLock lock,
        @Nullable Owner owner,
        boolean deviates,
        boolean isLookedUp) {

    public static StageExecution first(FlowVersion version, Stage stage, @Nullable Owner owner) {
        return new StageExecution(version, stage, null, null, owner, false, false);
    }

    public StageExecution with(RunLock newLock) {
        return new StageExecution(version, stage, before, newLock, owner, deviates, isLookedUp);
    }

    // ENFORCE does not accept the run any more after such a stage.
    public StageExecution deviating() {
        return new StageExecution(version, stage, before, lock, owner, true, isLookedUp);
    }

    public void release() {
        if (lock != null) {
            lock.release();
        }
    }

    // Whether this stage brings the run or its end to the store.
    boolean needsLock() {
        return lock == null && (stage.isStoredIn(StoragePolicy.SERVER) || before != null && stage.storesEnd());
    }

    public Map<String, Object> context() {
        return before == null || !version.contextPropagationEnabled() ? Map.of() : before.context();
    }

    public boolean keepsContext() {
        return version.contextPropagationEnabled() && stage.state() != null;
    }

    // The context is what the handler left. Not all of it has to be kept. Empty after a last stage.
    public Optional<Run> succeed(Map<String, Object> context, Instant now) {
        Stage.StoredState state = stage.state();
        if (state == null) {
            return Optional.empty();
        }
        Map<String, Object> kept = keepsContext() ? keep(context, state.contextKeys()) : Map.of();
        return Optional.of(before == null ? start(state, kept, now) : moveOn(before, state, kept, now));
    }

    public IndexChange indexChange(@Nullable Run next, LimitedLog log) {
        return RunIndex.change(version, before, next, log);
    }

    private Run start(Stage.StoredState state, Map<String, Object> context, Instant now) {
        boolean isServerSide = stage.isStoredIn(StoragePolicy.SERVER);
        return new Run(
                lock == null ? Run.newId() : lock.runId(),
                version.id(),
                stage.key(),
                1,
                isServerSide ? 1 : 0,
                deviates,
                now,
                now,
                expiry(state, now, now),
                isServerSide ? null : now.plus(LongestWay.onClientSide(version, stage)),
                owner,
                context);
    }

    private Run moveOn(Run run, Stage.StoredState state, Map<String, Object> context, Instant now) {
        boolean isServerSide = stage.isStoredIn(StoragePolicy.SERVER);
        return new Run(
                run.id(),
                version.id(),
                stage.key(),
                run.stageKey().equals(stage.key()) ? run.stageCount() + 1 : 1,
                isServerSide && !run.isServerSide() ? run.visit() + 1 : run.visit(),
                deviates || run.deviated(),
                run.startedAt(),
                now,
                expiry(state, run.startedAt(), now),
                isServerSide ? null : clientStayEndsAt(run, now),
                owner,
                context);
    }

    private Instant clientStayEndsAt(Run run, Instant now) {
        return run.clientStayEndsAt() == null
                ? now.plus(LongestWay.onClientSide(version, stage))
                : run.clientStayEndsAt();
    }

    // Until when the client needs the reference. A webhook can move the run on without it.
    public Instant referenceEndsAt(Run next) {
        Instant longest = next.lastTransitionAt().plus(LongestWay.onServerSide(version, stage));
        return earliest(longest, next.startedAt().plus(Run.LONGEST));
    }

    private static Instant expiry(Stage.StoredState state, Instant startedAt, Instant now) {
        return earliest(now.plus(state.timeToLive()), startedAt.plus(Run.LONGEST));
    }

    private static Instant earliest(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }

    private static Map<String, Object> keep(Map<String, Object> context, @Nullable Set<String> contextKeys) {
        Map<String, Object> kept = new LinkedHashMap<>(context);
        if (contextKeys != null) {
            kept.keySet().retainAll(contextKeys);
        }
        return kept;
    }
}
