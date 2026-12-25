package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import java.time.Clock;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Sets up Guardian in a Servlet application. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "guardian.enabled", matchIfMissing = true)
@EnableConfigurationProperties(GuardianProperties.class)
public class GuardianAutoConfiguration {

    @Bean
    ConfigurationRefresher guardianConfigurationRefresher(GuardianProperties properties, Environment environment) {
        ServerConnection connection =
                ConnectionFactory.create(properties, environment.getProperty("spring.application.name"));
        GuardianProperties.Configuration configuration = properties.configuration();
        Clock clock = Clock.systemUTC();
        return new ConfigurationRefresher(
                new ConfigurationClient(connection, configuration.requestTimeout(), clock),
                new RefreshSettings(
                        configuration.refreshInterval(), configuration.startupTimeout(), configuration.required()),
                clock);
    }

    @Bean
    ConfigurationLifecycle guardianConfigurationLifecycle(ConfigurationRefresher refresher) {
        return new ConfigurationLifecycle(refresher);
    }

    /** Only when the application has the actuator. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(SanitizingFunction.class)
    static class ActuatorConfiguration {

        @Bean
        SanitizingFunction guardianSecretSanitizer() {
            return new SecretSanitizer();
        }
    }
}
