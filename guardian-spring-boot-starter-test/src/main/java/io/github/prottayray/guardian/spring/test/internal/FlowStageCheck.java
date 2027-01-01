package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ResolutionPolicy;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileStage;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileValidator;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class FlowStageCheck {

    private static final int DAYS_OF_RUN = 30;
    private static final long LONGEST_RUN_MS = Duration.ofDays(DAYS_OF_RUN).toMillis();
    private static final long LONGEST_IN_COOKIE_MS = Duration.ofDays(1).toMillis();

    private final FileFlow flow;
    private final FileStage stage;
    private final List<String> problems;

    FlowStageCheck(FileFlow flow, FileStage stage, List<String> problems) {
        this.flow = flow;
        this.stage = stage;
        this.problems = problems;
    }

    void check() {
        checkPolicy();
        checkLookup();
        checkIndex();
        if (flow.hasNext(stage)) {
            checkStorage();
        } else if (stage.storagePolicy() == StoragePolicy.CLIENT
                || stage.ttlMs() != null
                || stage.contextKeys() != null
                || isIndexed()) {
            report("is a last one, so it cannot have a ttlMs, contextKeys, indexParams or the storagePolicy CLIENT");
        }
        checkDelay(stage.validator());
        checkRepetition(stage.validator());
    }

    private void checkPolicy() {
        boolean isFirst = !flow.hasPrevious(stage);
        if (isFirst != (stage.identifier().resolutionPolicy() == ResolutionPolicy.INITIALIZE)) {
            report(
                    isFirst
                            ? "is the first one, so it needs the resolutionPolicy INITIALIZE"
                            : "is not the first one, so it cannot use INITIALIZE");
        }
    }

    private void checkLookup() {
        ResolutionPolicy policy = stage.identifier().resolutionPolicy();
        boolean usesLookup =
                policy == ResolutionPolicy.IDENTIFIER_ONLY || policy == ResolutionPolicy.COOKIE_OR_IDENTIFIER;
        if (usesLookup && stage.identifier().lookupParams() == null) {
            report("needs lookupParams, because it uses " + policy);
        }
        if (!usesLookup && stage.identifier().lookupParams() != null) {
            report("has lookupParams, but " + policy + " does not use them");
        }
        if (!flow.contextPropagationEnabled() && (usesLookup || isIndexed())) {
            report("uses a lookup or indexParams, which need contextPropagationEnabled");
        }
    }

    private void checkIndex() {
        if (isIndexed() && stage.storagePolicy() != StoragePolicy.SERVER) {
            report("has indexParams, which need the storagePolicy SERVER");
        }
    }

    private boolean isIndexed() {
        return stage.identifier().indexParams() != null;
    }

    private void checkStorage() {
        if (stage.storagePolicy() == null || stage.ttlMs() == null) {
            report("is not a last one, so it needs a storagePolicy and ttlMs");
            return;
        }
        long longest = stage.storagePolicy() == StoragePolicy.CLIENT ? LONGEST_IN_COOKIE_MS : LONGEST_RUN_MS;
        if (stage.ttlMs() < 1 || stage.ttlMs() > longest) {
            report("needs a ttlMs between 1 and " + longest + " with " + stage.storagePolicy());
        }
    }

    private void checkDelay(FileValidator validator) {
        if (validator.delayMinMs() < 0 || isBelow(validator.delayMaxMs(), validator.delayMinMs())) {
            report("needs a delayMinMs of at least 0, and a delayMaxMs that is not below it");
        }
        if (!flow.hasPrevious(stage) && (validator.delayMinMs() > 0 || validator.delayMaxMs() != null)) {
            report("is the first one, so it cannot have a delay");
        }
    }

    private void checkRepetition(FileValidator validator) {
        if (validator.repeatMin() < 1 || isBelow(validator.repeatMax(), validator.repeatMin())) {
            report("needs a repeatMin of at least 1, and a repeatMax that is not below it");
        }
        if (validator.allowsRepetition() != flow.repeats(stage)) {
            report(
                    flow.repeats(stage)
                            ? "has a connector to itself, so it needs a repeatMax above 1, or null for no limit"
                            : "can happen more than once, so it needs a connector to itself");
        }
    }

    private static boolean isBelow(@Nullable Long maximum, long minimum) {
        return maximum != null && maximum < minimum;
    }

    private void report(String problem) {
        problems.add("Stage \"" + stage.name() + "\" " + problem);
    }
}
