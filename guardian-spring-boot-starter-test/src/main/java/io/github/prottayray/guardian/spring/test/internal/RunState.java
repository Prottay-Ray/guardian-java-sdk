package io.github.prottayray.guardian.spring.test.internal;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/*
 * stages: names of the stages after which a run can be
 * lastStages: names of the stages that end a run
 * stage: the last stage that was done, null without a run
 * hint: what happened before, empty when it says nothing
 */
record RunState(
        String flow,
        List<String> stages,
        List<String> lastStages,
        @Nullable String stage,
        Map<String, Object> context,
        String hint) {

    // Null when a run can be at this stage.
    @Nullable String problemWithStage(String name) {
        if (stages.contains(name)) {
            return null;
        }
        return lastStages.contains(name)
                ? "A run ends with the last stage \"" + name + "\", so it is never there. Use hasNoRun()"
                : "The flow \"" + flow + "\" has no stage \"" + name + "\". Its stages are " + stages + " and "
                        + lastStages;
    }

    // The end of a sentence, such as "it is at ...".
    String describe() {
        return (stage == null ? "there is no run of \"" + flow + "\"" : "it is at \"" + stage + "\"")
                + (hint.isEmpty() ? "" : ".\n" + hint);
    }
}
