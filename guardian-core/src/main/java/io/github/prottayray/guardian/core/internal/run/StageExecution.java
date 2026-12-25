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
        Map<String, Object> kept = keepsContext() ? keep(context, state.contextWhitelist()) : Map.of();
        return Optional.of(before == null ? start(state, kept, now) : moveOn(before, state, kept, now));
    }

    private Run start(Stage.StoredState state, Map<String, Object> context, Instant now) {
        return new Run(
                Run.newId(),
                version.id(),
                stage.id(),
                1,
                0,
                deviates,
                now,
                now,
                expiry(state, now, now),
                now.plus(CookieStay.longestFrom(version, stage)),
                context);
    }

    private Run moveOn(Run run, Stage.StoredState state, Map<String, Object> context, Instant now) {
        return new Run(
                run.id(),
                version.id(),
                stage.id(),
                run.stageId() == stage.id() ? run.stageCount() + 1 : 1,
                run.visit(),
                deviates || run.deviated(),
                run.startedAt(),
                now,
                expiry(state, run.startedAt(), now),
                run.cookieStayEndsAt(),
                context);
    }

    private static Instant expiry(Stage.StoredState state, Instant startedAt, Instant now) {
        Instant next = now.plus(state.timeToLive());
        Instant latest = startedAt.plus(Run.LONGEST);
        return next.isBefore(latest) ? next : latest;
    }

    private static Map<String, Object> keep(Map<String, Object> context, @Nullable Set<String> whitelist) {
        Map<String, Object> kept = new LinkedHashMap<>(context);
        if (whitelist != null) {
            kept.keySet().retainAll(whitelist);
        }
        return kept;
    }
}
