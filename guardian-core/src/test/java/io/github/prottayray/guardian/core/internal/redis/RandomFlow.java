package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * A flow of three to five stages with random storage, times and connectors. Each stage leads at least to the next one,
 * and no stage leads to the first one.
 *
 * @param onServerSide whether the run is in Redis after each stage, and for the last one, whether Redis has its end
 * @param minutes how long the next stage can take
 */
record RandomFlow(List<Boolean> onServerSide, List<Integer> minutes, List<List<Integer>> successors) {

    static RandomFlow create(Random random) {
        int size = random.nextInt(3, 6);
        List<Boolean> onServerSide = new ArrayList<>();
        List<Integer> minutes = new ArrayList<>();
        List<List<Integer>> successors = new ArrayList<>();
        for (int stage = 0; stage < size - 1; stage++) {
            onServerSide.add(random.nextInt(3) == 0);
            minutes.add(random.nextInt(1, 3));
            TreeSet<Integer> next = new TreeSet<>(List.of(stage + 1));
            IntStream.range(1, size).filter(other -> random.nextInt(4) == 0).forEach(next::add);
            successors.add(List.copyOf(next));
        }
        onServerSide.add(random.nextBoolean());
        minutes.add(0);
        successors.add(List.of());
        return new RandomFlow(onServerSide, minutes, successors);
    }

    int size() {
        return minutes.size();
    }

    static String nameOf(int stage) {
        return "s" + stage;
    }

    FlowBuilder toFlow() {
        FlowBuilder flow = FlowBuilder.flow(1);
        for (int stage = 0; stage < size(); stage++) {
            flow.separateStage(
                    nameOf(stage),
                    "storagePolicy",
                    onServerSide.get(stage) ? "SERVER" : "CLIENT",
                    "ttlMs",
                    Integer.toString(minutes.get(stage) * 60_000),
                    "repeatMax",
                    "null");
            for (int next : successors.get(stage)) {
                flow.connect(stage + 1, next + 1);
            }
        }
        return flow;
    }

    @Override
    public String toString() {
        return IntStream.range(0, size())
                .mapToObj(stage -> stage + (onServerSide.get(stage) ? " SERVER " : " CLIENT ") + minutes.get(stage)
                        + "min -> " + successors.get(stage))
                .collect(Collectors.joining("; "));
    }
}
