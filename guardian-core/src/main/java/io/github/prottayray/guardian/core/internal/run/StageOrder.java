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
    static Optional<String> findProblem(FlowVersion version, Run run, Stage next, Instant now) {
        Stage current = version.stage(run.stageId()).orElse(null);
        if (current == null || !version.connects(current, next)) {
            return Optional.of("it cannot follow " + (current == null ? "an unknown stage" : quote(current)));
        }
        StageOrder order = new StageOrder(current, next, run);
        return Optional.ofNullable(order.repetitionProblem())
                .or(() -> Optional.ofNullable(order.timingProblem(Duration.between(run.lastTransitionAt(), now))));
    }

    private @Nullable String repetitionProblem() {
        if (next.id() == current.id()) {
            Long maximum = next.validator().repeatMax();
            return maximum == null || run.stageCount() < maximum
                    ? null
                    : "it was already done " + run.stageCount() + " times, and " + maximum + " is the maximum";
        }
        long minimum = current.validator().repeatMin();
        return run.stageCount() >= minimum
                ? null
                : quote(current) + " was only done " + run.stageCount() + " times, and " + minimum + " is the minimum";
    }

    private @Nullable String timingProblem(Duration sinceLastStage) {
        StageValidator validator = next.validator();
        if (sinceLastStage.plus(Run.CLOCK_TOLERANCE).compareTo(validator.delayMin()) < 0) {
            return "it came " + sinceLastStage + " after the stage before, and " + validator.delayMin()
                    + " is the minimum";
        }
        Duration maximum = validator.delayMax();
        return maximum == null || sinceLastStage.minus(Run.CLOCK_TOLERANCE).compareTo(maximum) <= 0
                ? null
                : "it came " + sinceLastStage + " after the stage before, and " + maximum + " is the maximum";
    }

    private static String quote(Stage stage) {
        return "stage \"" + stage.name() + "\"";
    }
}
