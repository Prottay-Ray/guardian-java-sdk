package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * What a request can do with a run.
 *
 * @param owner to whom the run belongs after the stage, null for nobody
 * @param isLookedUp whether a lookup found the run, and not what the client sent
 */
record StageCandidates(
        FlowVersion version,
        Run run,
        @Nullable RunLock lock,
        @Nullable Owner owner,
        boolean isLookedUp) {

    /** The stages that can follow now, and then the others. A first stage starts a new run when it cannot follow. */
    List<StageExecution> inOrder(List<Stage> stages) {
        Set<Stage> following = version.stage(run.stageKey())
                .map(version::successors)
                .map(Set::copyOf)
                .orElse(Set.of());
        return Stream.concat(
                        stages.stream().filter(following::contains),
                        stages.stream().filter(stage -> !following.contains(stage) && !stage.startsRun()))
                .map(stage -> new StageExecution(version, stage, run, lock, owner, false, isLookedUp))
                .toList();
    }
}
