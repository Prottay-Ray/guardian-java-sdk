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

/**
 * A stage that the handler of a request is about to do.
 *
 * @param before the run so far, null when this stage starts one
 * @param lock the lock of the run, null when it is not in the store before or after the stage
 * @param owner to whom the run belongs after the stage, null for nobody
 * @param deviates whether the request breaks a rule that is not enforced, or is not checked at all
 * @param isLookedUp whether a lookup found the run. Then nobody knows who sent the request, so the client gets nothing
 */
public record StageExecution(
        FlowVersion version,
        Stage stage,
        @Nullable Run before,
        @Nullable RunLock lock,
        @Nullable Owner owner,
        boolean deviates,
        boolean isLookedUp) {

    /** A stage that starts a run. */
    public static StageExecution first(FlowVersion version, Stage stage, @Nullable Owner owner) {
        return new StageExecution(version, stage, null, null, owner, false, false);
    }

    public StageExecution with(RunLock newLock) {
        return new StageExecution(version, stage, before, newLock, owner, deviates, isLookedUp);
    }

    /** The same stage, after which {@code ENFORCE} does not accept the run any more. */
    public StageExecution deviating() {
        return new StageExecution(version, stage, before, lock, owner, true, isLookedUp);
    }

    /** Ends the lock of the run, if it has one and nothing was saved. */
    public void release() {
        if (lock != null) {
            lock.release();
        }
    }

    /** Whether the run still has to be locked, because this stage brings it or its end to the store. */
    boolean needsLock() {
        return lock == null && (stage.isStoredIn(StoragePolicy.SERVER) || before != null && stage.storesEnd());
    }

    /** The context that the handler sees. */
    public Map<String, Object> context() {
        return before == null || !version.contextPropagationEnabled() ? Map.of() : before.context();
    }

    /** Whether something of the context is kept after this stage. */
    public boolean keepsContext() {
        return version.contextPropagationEnabled() && stage.state() != null;
    }

    /**
     * Moves the run on.
     *
     * @param context what the handler left, before the whitelist
     * @return empty after a last stage
     */
    public Optional<Run> succeed(Map<String, Object> context, Instant now) {
        Stage.StoredState state = stage.state();
        if (state == null) {
            return Optional.empty();
        }
        Map<String, Object> kept = keepsContext() ? keep(context, state.contextWhitelist()) : Map.of();
        return Optional.of(before == null ? start(state, kept, now) : moveOn(before, state, kept, now));
    }

    /** By which values lookups find the run from now on. */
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

    /** Until when the client needs the reference. A webhook can move the run on without the client. */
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

    private static Map<String, Object> keep(Map<String, Object> context, @Nullable Set<String> whitelist) {
        Map<String, Object> kept = new LinkedHashMap<>(context);
        if (whitelist != null) {
            kept.keySet().retainAll(whitelist);
        }
        return kept;
    }
}
