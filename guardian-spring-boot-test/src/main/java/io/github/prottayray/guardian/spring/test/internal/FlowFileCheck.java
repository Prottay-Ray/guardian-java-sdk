package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileConnector;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileStage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Finds what guardian-server would refuse about the stages and connectors of a flow. The SDK relies on it, and nobody
 * has checked a file that was written by hand.
 */
final class FlowFileCheck {

    private final FileFlow flow;
    private final List<String> problems = new ArrayList<>();

    private FlowFileCheck(FileFlow flow) {
        this.flow = flow;
    }

    /** Returns everything that is wrong. */
    static List<String> problemsOf(FileFlow flow) {
        FlowFileCheck check = new FlowFileCheck(flow);
        check.checkNames();
        // Without the right keys, the rest would only be misleading.
        if (check.problems.isEmpty()) {
            check.checkOrder();
            flow.stages().forEach(stage -> new FlowStageCheck(flow, stage, check.problems).check());
        }
        return check.problems;
    }

    private void checkNames() {
        requireUnique("stageKey", FileStage::key);
        requireUnique("name", FileStage::name);
        Set<String> keys = new HashSet<>();
        flow.stages().forEach(stage -> keys.add(stage.key()));
        for (FileConnector connector : flow.connectors()) {
            for (String key : List.of(connector.from(), connector.to())) {
                if (!keys.contains(key)) {
                    problems.add("A connector names the stageKey \"" + key + "\", but no stage has it");
                }
            }
        }
    }

    private void requireUnique(String field, Function<FileStage, String> value) {
        Set<String> known = new HashSet<>();
        for (FileStage stage : flow.stages()) {
            if (value.apply(stage).isBlank()) {
                problems.add("A stage has an empty " + field);
            } else if (!known.add(value.apply(stage))) {
                problems.add("Several stages have the " + field + " \"" + value.apply(stage) + "\"");
            }
        }
    }

    private void checkOrder() {
        List<FileStage> first =
                flow.stages().stream().filter(stage -> !flow.hasPrevious(stage)).toList();
        List<FileStage> last =
                flow.stages().stream().filter(stage -> !flow.hasNext(stage)).toList();
        if (first.size() != 1) {
            problems.add(
                    "A flow needs exactly one first stage, to which no connector leads. This one has " + names(first));
        }
        if (last.isEmpty()) {
            problems.add("A flow needs at least one last stage, from which no connector leads away");
        }
        if (first.size() == 1 && !last.isEmpty()) {
            reportOthers(
                    reachable(first, FileConnector::from, FileConnector::to),
                    " cannot be reached from the first stage");
            reportOthers(reachable(last, FileConnector::to, FileConnector::from), " never leads to a last stage");
        }
    }

    private void reportOthers(Set<String> reached, String problem) {
        flow.stages().stream().filter(stage -> !reached.contains(stage.key())).forEach(stage -> report(stage, problem));
    }

    private Set<String> reachable(
            List<FileStage> starts, Function<FileConnector, String> from, Function<FileConnector, String> to) {
        Set<String> reached = new HashSet<>();
        starts.forEach(stage -> reached.add(stage.key()));
        boolean isGrowing = true;
        while (isGrowing) {
            isGrowing = false;
            for (FileConnector connector : flow.connectors()) {
                isGrowing |= reached.contains(from.apply(connector)) && reached.add(to.apply(connector));
            }
        }
        return reached;
    }

    private void report(FileStage stage, String problem) {
        problems.add("Stage \"" + stage.name() + "\"" + problem);
    }

    private static List<String> names(List<FileStage> stages) {
        return stages.stream().map(FileStage::name).toList();
    }
}
