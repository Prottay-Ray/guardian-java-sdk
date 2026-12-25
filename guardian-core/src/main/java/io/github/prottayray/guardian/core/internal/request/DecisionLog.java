package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Problem;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes to the log which requests flows refuse. When many are refused for the same reason, it writes the first ones of
 * each minute, and then how many more there were. Otherwise they could fill the disk.
 */
public final class DecisionLog implements DecisionListener, AutoCloseable {

    static final int LINES_PER_MINUTE = 5;

    private static final Logger LOG = LoggerFactory.getLogger(DecisionLog.class);

    // Stays small, because the number of stages is limited, and so is what can be wrong with a request.
    private final Map<String, Long> refusals = new ConcurrentHashMap<>();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "guardian-log");
        thread.setDaemon(true);
        return thread;
    });

    /** Writes a summary every minute from now on. */
    public DecisionLog start() {
        executor.scheduleAtFixedRate(this::summarize, 1, 1, TimeUnit.MINUTES);
        return this;
    }

    @Override
    public void refused(FlowResult result) {
        String request = describe(result);
        Problem problem = result.problem();
        if (refusals.merge(request + ": " + kindOf(problem), 1L, Long::sum) <= LINES_PER_MINUTE) {
            LOG.info("{}: {}", request, problem == null ? "" : problem.text());
        }
    }

    // Names and IDs only, because the path and all values can be private.
    private static String describe(FlowResult result) {
        Stage stage = result.stage();
        return "Flow \"" + result.flow().name() + "\" (" + result.flow().id() + ") "
                + (result.isEnforced() ? "blocked" : "would block") + " a request for "
                + (stage == null ? "one of its stages" : "stage \"" + stage.name() + "\" (" + stage.id() + ")");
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

    /** Writes how many refusals are missing in the log, and counts from the beginning again. */
    void summarize() {
        for (String kind : refusals.keySet()) {
            Long count = refusals.remove(kind);
            if (count != null && count > LINES_PER_MINUTE) {
                LOG.info("{} more times in the last minute: {}", count - LINES_PER_MINUTE, kind);
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        summarize();
    }
}
