package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshHistory;
import io.github.prottayray.guardian.core.internal.configuration.UnusableVersion;
import io.github.prottayray.guardian.core.internal.redis.RedisState;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.spring.internal.RefusalDispatcher;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.TimeGauge;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;

/** Shows the state of the configuration and of Redis. */
public final class StateMetrics {

    private static final double MILLISECONDS = 1_000.0;

    private final MeterRegistry registry;

    public StateMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * Shows how old the configuration is, how refreshing goes, and which versions cannot be used. Forgets what was
     * counted for versions that are gone.
     */
    public void show(ConfigurationRefresher refresher) {
        RefreshHistory history = refresher.history();
        TimeGauge.builder("guardian.configuration.age", history, TimeUnit.SECONDS, StateMetrics::age)
                .description("Time since the configuration was up to date. Infinite when there is none")
                .register(registry);
        showRefreshes(history, "succeeded", "none", RefreshHistory::successes);
        for (Reason reason : Reason.values()) {
            showRefreshes(history, "failed", reason.name().toLowerCase(Locale.ROOT), failed -> failed.failures(reason));
        }
        MultiGauge unusable = MultiGauge.builder("guardian.unusable.versions")
                .description("1 for each version that this application received but cannot use")
                .register(registry);
        MultiGauge unreadable = MultiGauge.builder("guardian.unreadable.settings")
                .description("1 for each flow whose newest setting this application cannot read")
                .register(registry);
        refresher.tell(configuration -> {
            showUnusable(unusable, configuration);
            showUnreadable(unreadable, configuration);
            DecisionMetrics.keepOnly(configuration, registry);
        });
    }

    private static double age(RefreshHistory history) {
        return history.upToDateAt()
                .map(time -> Duration.between(time, Instant.now()).toMillis() / MILLISECONDS)
                .orElse(Double.POSITIVE_INFINITY);
    }

    private void showRefreshes(
            RefreshHistory history, String result, String reason, ToDoubleFunction<RefreshHistory> count) {
        FunctionCounter.builder("guardian.configuration.refreshes", history, count)
                .description("How often this application asked guardian-server for changes")
                .tags("result", result, "reason", reason)
                .register(registry);
    }

    private static void showUnusable(MultiGauge gauge, Configuration configuration) {
        gauge.register(
                configuration.unusableVersions().stream()
                        .map(version -> MultiGauge.Row.of(
                                FlowTags.of(version.flowId(), version.flowName())
                                        .and(FlowTags.VERSION, Long.toString(version.versionNumber()))
                                        .and("mode", modeOf(version), "effect", nameOf(version.effect())),
                                1))
                        .toList(),
                true);
    }

    private static void showUnreadable(MultiGauge gauge, Configuration configuration) {
        gauge.register(
                configuration.unreadableSettings().stream()
                        .map(setting -> MultiGauge.Row.of(
                                FlowTags.of(setting.flowId(), setting.flowName())
                                        .and("effect", setting.usesLastSetting() ? "last_setting" : "unprotected"),
                                1))
                        .toList(),
                true);
    }

    // The mode says what an effect means: only ENFORCE blocks requests.
    private static String modeOf(UnusableVersion version) {
        return version.enabled() ? nameOf(version.enforcementMode()) : "off";
    }

    private static String nameOf(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** Shows whether Redis can be used. */
    public void show(RedisStores stores) {
        if (stores.state() != RedisState.NOT_CONFIGURED) {
            showState("guardian.redis.available", "1 when Guardian can use Redis", stores, RedisState.AVAILABLE);
            showState("guardian.redis.paused", "1 while Guardian pauses after failures", stores, RedisState.PAUSED);
        }
    }

    private void showState(String name, String description, RedisStores stores, RedisState state) {
        Gauge.builder(name, stores, current -> current.state() == state ? 1 : 0)
                .description(description)
                .register(registry);
    }

    /** Shows how many refusals a slow listener missed. */
    public void show(RefusalDispatcher dispatcher) {
        if (dispatcher.hasListeners()) {
            FunctionCounter.builder("guardian.refusals.dropped", dispatcher, RefusalDispatcher::dropped)
                    .description("Refusals that no FlowRefusalListener heard about, because they are too slow")
                    .register(registry);
        }
    }
}
