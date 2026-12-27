package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.StageValidator;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks whether a stage may follow now: its order, repetition and timing. */
final class StageOrder {

    private final Stage current;
    private final Stage next;
    private final Run run;

    private StageOrder(Stage current, Stage next, Run run) {
        this.current = current;
        this.next = next;
        this.run = run;
    }

    /** Returns what is wrong, or nothing. */
    static Optional<Problem> findProblem(FlowVersion version, Run run, Stage next, Instant now) {
        Stage current = version.stage(run.stageKey()).orElse(null);
        if (current == null || !version.connects(current, next)) {
            return Optional.of(new Problem(
                    Rule.ORDER, "it cannot follow " + (current == null ? "an unknown stage" : quote(current))));
        }
        StageOrder order = new StageOrder(current, next, run);
        return Optional.ofNullable(order.repetitionProblem())
                .or(() -> Optional.ofNullable(order.timingProblem(timeBetween(run.lastTransitionAt(), now))));
    }

    /** Never negative. The clock of Redis can go back, for example after a failover, and no limit can be below zero. */
    private static Duration timeBetween(Instant lastStage, Instant now) {
        return now.isBefore(lastStage) ? Duration.ZERO : Duration.between(lastStage, now);
    }

    private @Nullable Problem repetitionProblem() {
        if (next.key().equals(current.key())) {
            Long maximum = next.validator().repeatMax();
            return maximum == null || run.stageCount() < maximum
                    ? null
                    : new Problem(
                            Rule.REPETITION,
                            "it was already done " + run.stageCount() + " times, and " + maximum + " is the maximum");
        }
        long minimum = current.validator().repeatMin();
        return run.stageCount() >= minimum
                ? null
                : new Problem(
                        Rule.REPETITION,
                        quote(current) + " was only done " + run.stageCount() + " times, and " + minimum
                                + " is the minimum");
    }

    private @Nullable Problem timingProblem(Duration sinceLastStage) {
        StageValidator validator = next.validator();
        Duration tolerance = run.timingTolerance();
        if (sinceLastStage.plus(tolerance).compareTo(validator.delayMin()) < 0) {
            return new Problem(
                    Rule.TOO_EARLY,
                    "it came " + sinceLastStage + " after the stage before, and " + validator.delayMin()
                            + " is the minimum");
        }
        Duration maximum = validator.delayMax();
        return maximum == null || sinceLastStage.minus(tolerance).compareTo(maximum) <= 0
                ? null
                : new Problem(
                        Rule.TOO_LATE,
                        "it came " + sinceLastStage + " after the stage before, and " + maximum + " is the maximum");
    }

    private static String quote(Stage stage) {
        return "stage \"" + stage.name() + "\"";
    }
}
