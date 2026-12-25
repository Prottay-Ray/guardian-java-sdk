package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.internal.CurrentFlowContext;
import io.github.prottayray.guardian.spring.internal.GuardianFilter;
import io.github.prottayray.guardian.spring.internal.ProblemResponse;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Sets up Guardian in a Servlet application. */
@AutoConfiguration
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
    static class ProtectionConfiguration {

        private static final Logger LOG = LoggerFactory.getLogger(GuardianAutoConfiguration.class);
        // Spring Security has the order -100. Requests that it refuses never come to Guardian.
        private static final int AFTER_SPRING_SECURITY = -50;

        @Bean
        GuardianSettings guardianSettings(GuardianProperties properties, Environment environment) {
            return GuardianSettings.from(properties, environment.getProperty("spring.application.name"));
        }

        @Bean
        ConfigurationRefresher guardianConfigurationRefresher(
                GuardianProperties properties, GuardianSettings settings) {
            GuardianProperties.Configuration configuration = properties.configuration();
            Clock clock = Clock.systemUTC();
            return new ConfigurationRefresher(
                    new ConfigurationClient(settings.connection(), configuration.requestTimeout(), clock),
                    store(configuration, settings),
                    new RefreshSettings(
                            configuration.refreshInterval(), configuration.startupTimeout(), configuration.required()),
                    clock);
        }

        private static @Nullable ConfigurationStore store(
                GuardianProperties.Configuration configuration, GuardianSettings settings) {
            if (configuration.file() == null) {
                LOG.info("The Guardian configuration is not saved, so this application cannot start while"
                        + " guardian-server is down. Set guardian.configuration.file to change this");
                return null;
            }
            return new ConfigurationFile(
                    configuration.file(),
                    settings.keyRing(),
                    settings.connection().serviceName(),
                    settings.connection().audienceId());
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
        FilterRegistrationBean<GuardianFilter> guardianFilter(
                ConfigurationRefresher refresher, GuardianSettings settings, BlockedRequestHandler handler) {
            FlowGuard guard = new FlowGuard(refresher, settings.keyRing(), settings.cookies(), Clock.systemUTC());
            FilterRegistrationBean<GuardianFilter> registration = new FilterRegistrationBean<>(
                    new GuardianFilter(guard, handler, settings.cookies(), settings.bodyLimits()));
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
