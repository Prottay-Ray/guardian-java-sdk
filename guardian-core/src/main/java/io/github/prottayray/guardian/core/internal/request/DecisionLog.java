package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Problem;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** Writes to the log which requests flows refuse. */
public final class DecisionLog implements DecisionListener {

    private static final Logger LOG = LoggerFactory.getLogger(DecisionLog.class);

    private final LimitedLog log;

    public DecisionLog(LimitedLog log) {
        this.log = log;
    }

    @Override
    public void refused(FlowResult result) {
        String request = describe(result);
        Long version = result.versionOfRun();
        Problem problem = result.problem();
        log.write(
                LOG,
                Level.INFO,
                request + ": " + kindOf(problem),
                request + (version == null ? "" : " of version " + version) + ": "
                        + (problem == null ? "" : problem.text()));
    }

    // Names and IDs only, because the path and all values can be private.
    private static String describe(FlowResult result) {
        NamedStage stage = result.stage();
        return "Flow \"" + result.flow().name() + "\" (ID " + result.flow().id() + ") "
                + (result.isEnforced() ? "blocked" : "would block") + " a request for "
                + (stage == null ? "one of its stages" : "stage \"" + stage.name() + "\"");
    }

    // The text about timing says how much time passed, which is almost never the same.
    private static String kindOf(@Nullable Problem problem) {
        if (problem == null) {
            return "";
        }
        return switch (problem.rule()) {
            case TOO_EARLY -> "it came too early after the stage before";
            case TOO_LATE -> "it came too late after the stage before";
            default -> problem.text();
        };
    }
}
