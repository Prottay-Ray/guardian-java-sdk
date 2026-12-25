package io.github.prottayray.guardian.core.internal.log;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.event.Level;

/**
 * Writes what requests cause to the log. When the same happens again and again, it writes the first lines of each
 * minute, and then how many more there were. Otherwise somebody could fill the disk with requests.
 *
 * <p>What is the same is called its kind. It must not contain anything that a client can choose, and it is written too.
 */
public final class LimitedLog implements AutoCloseable {

    /** How many lines of a kind are written in a minute. */
    public static final int LINES_PER_MINUTE = 5;

    // Far more than an application has. It only limits the harm when a kind contains more than it should.
    static final int MAX_KINDS = 1_000;

    private static final String OTHER_KINDS = "Many different messages";

    private final Map<Kind, Long> lines = new ConcurrentHashMap<>();
    private final Set<Kind> writtenOnce = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "guardian-log");
        thread.setDaemon(true);
        return thread;
    });

    /** Writes a summary every minute from now on. */
    public LimitedLog start() {
        executor.scheduleAtFixedRate(this::summarize, 1, 1, TimeUnit.MINUTES);
        return this;
    }

    /** Writes a line whose text is always the same for its kind. */
    public void write(Logger logger, Level level, String text) {
        write(logger, level, text, text);
    }

    public void write(Logger logger, Level level, String kind, String text) {
        if (count(logger, level, kind) <= LINES_PER_MINUTE) {
            logger.atLevel(level).log(text);
        }
    }

    /** Writes a line that is always the same, and never again until the application starts again. */
    public void writeOnce(Logger logger, Level level, String text) {
        if (writtenOnce.size() < MAX_KINDS && writtenOnce.add(new Kind(logger, level, text))) {
            logger.atLevel(level).log(text);
        }
    }

    /** Writes an error that nobody expected. Only the first line of a minute has the stack trace, because it is long. */
    public void writeDefect(Logger logger, String text, Throwable defect) {
        String kind = text + ": " + describe(defect);
        long count = count(logger, Level.ERROR, kind);
        if (count <= LINES_PER_MINUTE) {
            logger.atError().setCause(count == 1 ? defect : null).log(kind);
        }
    }

    // Without the message, which can contain anything.
    private static String describe(Throwable defect) {
        StackTraceElement[] trace = defect.getStackTrace();
        return defect.getClass().getName() + (trace.length == 0 ? "" : " at " + trace[0]);
    }

    private long count(Logger logger, Level level, String text) {
        Kind kind = new Kind(logger, level, text);
        boolean isTooMuch = lines.size() >= MAX_KINDS && !lines.containsKey(kind);
        return lines.merge(isTooMuch ? new Kind(logger, level, OTHER_KINDS) : kind, 1L, Long::sum);
    }

    /** Writes how many lines are missing in the log, and counts from the beginning again. */
    public void summarize() {
        for (Kind kind : lines.keySet()) {
            @Nullable Long count = lines.remove(kind);
            if (count != null && count > LINES_PER_MINUTE) {
                kind.logger()
                        .atLevel(kind.level())
                        .log("{} more times in the last minute: {}", count - LINES_PER_MINUTE, kind.text());
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        summarize();
    }

    private record Kind(Logger logger, Level level, String text) {}
}
