package io.github.prottayray.guardian.core.internal.log;

import org.slf4j.Logger;

/*
 * Keeps a defect of Guardian away from the application. Catches what a mistake in the code causes, and a library in a
 * version that does not fit, which Java reports as an error and not as an exception. After other errors, such as
 * OutOfMemoryError, nobody can rely on anything.
 */
public final class Defects {

    private final Logger logger;
    private final LimitedLog log;

    public Defects(Logger logger, LimitedLog log) {
        this.logger = logger;
        this.log = log;
    }

    // The text says what the defect means. It must not contain anything that a client can choose.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public void contain(String text, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            write(text, defect);
        }
    }

    public void write(String text, Throwable defect) {
        log.writeDefect(logger, text, defect);
    }

    // For work in the background, which limits by itself how often it fails. Never fails either.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    public static void writeInBackground(Logger logger, String text, Throwable defect) {
        try {
            logger.error(text, defect);
        } catch (RuntimeException | LinkageError | StackOverflowError ignored) {
            // The library for the log can be the one that does not fit, and the work has to go on.
        }
    }
}
