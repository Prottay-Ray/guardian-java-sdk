package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import io.github.prottayray.guardian.core.internal.redis.RunStores;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.internal.CurrentFlowContext;
import io.github.prottayray.guardian.spring.internal.GuardianFilter;
import io.github.prottayray.guardian.spring.internal.ProblemResponse;
import io.github.prottayray.guardian.spring.internal.TimeListener;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/** Sets up Guardian in a Servlet application. */
@AutoConfiguration(
        afterName = {
            // They create the registry for metrics. Spring Boot 4 moved it.
            "org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration"
        })
public class GuardianAutoConfiguration {

    /** Always there, so that code which uses it also runs without Guardian. */
    @Bean
    @ConditionalOnMissingBean
    FlowContext guardianFlowContext() {
        return new CurrentFlowContext();
    }

    /** Everything that checks requests. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(name = "guardian.enabled", matchIfMissing = true)
    @EnableConfigurationProperties(GuardianProperties.class)
    @Import({
        DecisionConfiguration.class,
        MetricsConfiguration.class,
        SpringBoot3HealthConfiguration.class,
        SpringBoot4HealthConfiguration.class
    })
    static class ProtectionConfiguration {

        // Spring Security has the order -100. Requests that it refuses never come to Guardian.
        private static final int AFTER_SPRING_SECURITY = -50;

        @Bean
        GuardianSettings guardianSettings(
                GuardianProperties properties, Environment environment, ObjectProvider<SslBundles> bundles) {
            return GuardianSettings.from(
                    properties, environment.getProperty("spring.application.name"), bundles.getIfAvailable());
        }

        @Bean
        RunStores guardianRunStores(
                GuardianProperties properties,
                GuardianSettings settings,
                ObjectProvider<SslBundles> bundles,
                ObjectProvider<TimeListener> times) {
            return properties.redis().isConfigured()
                    ? RedisFactory.create(
                            properties.redis(),
                            settings.keyRing(),
                            bundles.getIfAvailable(),
                            times.getIfAvailable(() -> TimeListener.NONE))
                    : RunStores.none();
        }

        @Bean
        ConfigurationRefresher guardianConfigurationRefresher(
                GuardianProperties properties, GuardianSettings settings, RunStores stores) {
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

        @Bean
        @ConditionalOnMissingBean
        BlockedRequestHandler guardianBlockedRequestHandler() {
            return new ProblemResponse();
        }

        @Bean
        FlowGuard guardianFlowGuard(
                GuardianProperties properties,
                ConfigurationRefresher refresher,
                GuardianSettings settings,
                RunStores stores,
                ObjectProvider<DecisionListener> listeners) {
            int maxContextInRedis = (int) properties.redis().maxContextSize().toBytes();
            return new FlowGuard(
                    refresher,
                    new StorageSettings(settings.keyRing(), settings.cookies(), stores, maxContextInRedis),
                    Clock.systemUTC(),
                    DecisionListener.all(listeners.orderedStream().toList()));
        }

        @Bean
        FilterRegistrationBean<GuardianFilter> guardianFilter(
                FlowGuard guard,
                GuardianSettings settings,
                BlockedRequestHandler handler,
                ObjectProvider<TimeListener> times) {
            FilterRegistrationBean<GuardianFilter> registration = new FilterRegistrationBean<>(new GuardianFilter(
                    guard,
                    handler,
                    settings.cookies(),
                    settings.bodyLimits(),
                    times.getIfAvailable(() -> TimeListener.NONE)));
            registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC);
            registration.setOrder(AFTER_SPRING_SECURITY);
            return registration;
        }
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
