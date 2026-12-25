package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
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
 * @param deviates whether the request breaks a rule that is not enforced
 */
public record StageExecution(
        FlowVersion version, Stage stage, @Nullable Run before, boolean deviates) {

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
        Instant startedAt = before == null ? now : before.startedAt();
        boolean repeats = before != null && before.stageId() == stage.id();
        return Optional.of(new Run(
                before == null ? Run.newId() : before.id(),
                version.id(),
                stage.id(),
                repeats ? before.stageCount() + 1 : 1,
                before == null ? 0 : before.visit(),
                deviates || before != null && before.deviated(),
                startedAt,
                now,
                earliest(now.plus(state.timeToLive()), startedAt.plus(Run.LONGEST)),
                before == null ? now.plus(CookieStay.longestFrom(version, stage)) : before.cookieStayEndsAt(),
                keepsContext() ? keep(context, state.contextWhitelist()) : Map.of()));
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
