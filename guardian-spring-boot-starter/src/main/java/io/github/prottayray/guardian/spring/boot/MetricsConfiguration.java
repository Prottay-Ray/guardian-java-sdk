package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.spring.internal.RefusalDispatcher;
import io.github.prottayray.guardian.spring.internal.metrics.DecisionMetrics;
import io.github.prottayray.guardian.spring.internal.metrics.KeyMetrics;
import io.github.prottayray.guardian.spring.internal.metrics.StateMetrics;
import io.github.prottayray.guardian.spring.internal.metrics.TimeMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(MeterRegistry.class)
@ConditionalOnSingleCandidate(MeterRegistry.class)
class MetricsConfiguration {

    @Bean
    DecisionMetrics guardianDecisionMetrics(MeterRegistry registry) {
        return new DecisionMetrics(registry);
    }

    @Bean
    TimeMetrics guardianTimeMetrics(MeterRegistry registry, LimitedLog log) {
        return new TimeMetrics(registry, log);
    }

    // No other bean needs it, so an application with lazy beans would never create it.
    @Bean
    @Lazy(false)
    StateMetrics guardianStateMetrics(
            MeterRegistry registry,
            GuardianSettings settings,
            ConfigurationRefresher refresher,
            RedisStores stores,
            RefusalDispatcher dispatcher) {
        StateMetrics metrics = new StateMetrics(registry);
        KeyMetrics.show(settings.keyRing(), registry);
        metrics.show(refresher);
        metrics.show(stores);
        metrics.show(dispatcher);
        return metrics;
    }
}
