package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.internal.Callers;
import io.github.prottayray.guardian.spring.internal.CurrentFlowContext;
import io.github.prottayray.guardian.spring.internal.FilterSettings;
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
@Import(ReactiveApplicationCheck.class)
class GuardianAutoConfiguration {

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
        FirstFilterConfiguration.class,
        RefreshConfiguration.class,
        ReportConfiguration.class,
        StorageConfiguration.class,
        OwnerConfiguration.class,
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
        @ConditionalOnMissingBean
        BlockedRequestHandler guardianBlockedRequestHandler() {
            return new ProblemResponse();
        }

        @Bean
        FlowGuard guardianFlowGuard(
                ConfigurationRefresher refresher,
                StorageSettings storage,
                ObjectProvider<DecisionListener> listeners,
                LimitedLog log) {
            return new FlowGuard(
                    refresher,
                    storage,
                    Clock.systemUTC(),
                    DecisionListener.all(listeners.orderedStream().toList()),
                    log);
        }

        @Bean
        FilterRegistrationBean<GuardianFilter> guardianFilter(
                FlowGuard guard,
                GuardianSettings settings,
                BlockedRequestHandler handler,
                Callers callers,
                ObjectProvider<TimeListener> times) {
            FilterRegistrationBean<GuardianFilter> registration = new FilterRegistrationBean<>(new GuardianFilter(
                    guard,
                    handler,
                    new FilterSettings(settings.cookies(), settings.bodyLimits(), callers),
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
