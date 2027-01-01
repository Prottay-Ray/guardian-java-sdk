package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.spring.internal.TimeListener;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class TimeMetrics implements TimeListener {

    private final Map<Step, Timer> steps;
    private final Timer succeeded;
    private final Timer failed;

    public TimeMetrics(MeterRegistry registry) {
        Map<Step, Timer> timers = new EnumMap<>(Step.class);
        for (Step step : Step.values()) {
            timers.put(
                    step,
                    Timer.builder("guardian.overhead")
                            .description("Time that Guardian adds to a request")
                            .tag("step", step.name().toLowerCase(Locale.ROOT))
                            .register(registry));
        }
        steps = Collections.unmodifiableMap(timers);
        succeeded = redisCalls("succeeded", registry);
        failed = redisCalls("failed", registry);
    }

    private static Timer redisCalls(String result, MeterRegistry registry) {
        return Timer.builder("guardian.redis.calls")
                .description("Time that requests wait for Redis")
                .tag("result", result)
                .register(registry);
    }

    @Override
    public void worked(Step step, long nanoseconds) {
        // The constructor adds every step.
        Objects.requireNonNull(steps.get(step)).record(nanoseconds, TimeUnit.NANOSECONDS);
    }

    @Override
    public void askedRedis(boolean isSuccess, long nanoseconds) {
        (isSuccess ? succeeded : failed).record(nanoseconds, TimeUnit.NANOSECONDS);
    }
}
