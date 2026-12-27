package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.state.Handlers;
import io.github.prottayray.guardian.core.internal.state.InstanceReporter;
import io.github.prottayray.guardian.spring.internal.StageReports;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sets up how the flows are loaded and kept up to date. */
@Configuration(proxyBeanMethods = false)
class RefreshConfiguration {

    /** The name of the store that guardian-server knows. */
    private static final String REDIS = "REDIS";

    @Bean
    ConfigurationRefresher guardianConfigurationRefresher(
            GuardianProperties properties,
            GuardianSettings settings,
            RedisStores stores,
            ObjectProvider<Handlers> handlers,
            StageReports reports) {
        GuardianProperties.Configuration configuration = properties.configuration();
        Clock clock = Clock.systemUTC();
        ConfigurationClient client =
                new ConfigurationClient(settings.connection(), configuration.requestTimeout(), clock);
        ConfigurationRefresher refresher = new ConfigurationRefresher(
                client,
                ConfigurationStores.create(configuration, settings, stores),
                new RefreshSettings(
                        configuration.refreshInterval(),
                        configuration.startupTimeout(),
                        configuration.required(),
                        properties.redis().isConfigured(),
                        Set.copyOf(properties.monitoredFlows())),
                clock);
        InstanceReporter reporter = new InstanceReporter(
                client,
                properties.redis().isConfigured() ? REDIS : null,
                handlers.getIfAvailable(() -> Optional::empty),
                clock);
        reports.sendTo(reporter);
        refresher.afterRefresh(reporter::report);
        return refresher;
    }

    @Bean
    StageReports guardianStageReports() {
        return new StageReports();
    }

    @Bean
    ConfigurationLifecycle guardianConfigurationLifecycle(
            ConfigurationRefresher refresher, GuardianProperties properties) {
        return new ConfigurationLifecycle(refresher, MissingCopy.of(properties));
    }
}
