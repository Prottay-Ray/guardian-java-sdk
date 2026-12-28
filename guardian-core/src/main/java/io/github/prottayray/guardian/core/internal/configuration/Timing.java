package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Clock;
import java.util.SplittableRandom;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * What decides when something happens. With another one, a test does not have to wait.
 *
 * @param executors creates what runs the refreshes, once for each start of the application
 */
record Timing(Clock clock, RandomGenerator random, Supplier<ScheduledExecutorService> executors) {

    static Timing of(Clock clock) {
        // Not Random, whose first numbers are alike when the seeds are, as with instances that start at the same
        // moment.
        return new Timing(clock, new SplittableRandom(), Timing::newExecutor);
    }

    static ScheduledExecutorService newExecutor() {
        // A request can ask for a refresh at the moment when the application stops. That must not fail the request.
        return new ScheduledThreadPoolExecutor(
                1,
                task -> {
                    Thread thread = new Thread(task, "guardian-configuration");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.DiscardPolicy());
    }
}
