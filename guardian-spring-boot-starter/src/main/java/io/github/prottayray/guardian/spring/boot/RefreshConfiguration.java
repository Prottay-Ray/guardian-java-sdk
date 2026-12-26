package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sets up how the flows are loaded and kept up to date. */
@Configuration(proxyBeanMethods = false)
class RefreshConfiguration {

    @Bean
    ConfigurationRefresher guardianConfigurationRefresher(
            GuardianProperties properties, GuardianSettings settings, RedisStores stores) {
        GuardianProperties.Configuration configuration = properties.configuration();
        Clock clock = Clock.systemUTC();
        return new ConfigurationRefresher(
                new ConfigurationClient(settings.connection(), configuration.requestTimeout(), clock),
                ConfigurationStores.create(configuration, settings, stores),
                new RefreshSettings(
                        configuration.refreshInterval(),
                        configuration.startupTimeout(),
                        configuration.required(),
                        properties.redis().isConfigured()),
                clock);
    }

    @Bean
    ConfigurationLifecycle guardianConfigurationLifecycle(ConfigurationRefresher refresher) {
        return new ConfigurationLifecycle(refresher);
    }
}
