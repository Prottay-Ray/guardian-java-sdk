package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.spring.internal.TimeListener;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TimeMetrics implements TimeListener {

    private static final Logger LOG = LoggerFactory.getLogger(TimeMetrics.class);

    private final Defects defects;
    private final Map<Step, Timer> steps;
    private final Timer succeeded;
    private final Timer failed;

    public TimeMetrics(MeterRegistry registry, LimitedLog log) {
        defects = new Defects(LOG, log);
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
        record(Objects.requireNonNull(steps.get(step)), nanoseconds);
    }

    @Override
    public void askedRedis(boolean isSuccess, long nanoseconds) {
        record(isSuccess ? succeeded : failed, nanoseconds);
    }

    // For example when the registry of the application fails. No request may notice that.
    private void record(Timer timer, long nanoseconds) {
        defects.contain(
                "Guardian cannot report its times, so its metrics are incomplete",
                () -> timer.record(nanoseconds, TimeUnit.NANOSECONDS));
    }
}
