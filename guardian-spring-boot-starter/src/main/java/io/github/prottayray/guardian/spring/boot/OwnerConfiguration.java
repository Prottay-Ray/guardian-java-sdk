package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.spring.RunOwnerProvider;
import io.github.prottayray.guardian.spring.internal.Callers;
import io.github.prottayray.guardian.spring.internal.GuardianFilter;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.util.ClassUtils;

/** Sets up to whom runs belong. */
@Configuration(proxyBeanMethods = false)
class OwnerConfiguration {

    static final String PROPERTY = "guardian.run.owner";

    private static final Logger LOG = LoggerFactory.getLogger(OwnerConfiguration.class);

    @Bean
    Callers guardianCallers(
            GuardianProperties properties, ObjectProvider<RunOwnerProvider> providers, BeanFactory beans) {
        @Nullable RunOwnerProvider provider = providers.getIfAvailable();
        if (properties.run().owner() == GuardianProperties.Owner.AUTHENTICATED_USER) {
            requireOnlySpringSecurity(provider);
            provider = SecurityFactory.authenticatedUser(beans);
        }
        if (provider != null) {
            LOG.info(
                    "Runs of flows belong to users, whom {} finds. All services of a flow need the same names",
                    provider.getClass().getName());
        }
        return new Callers(provider);
    }

    private static void requireOnlySpringSecurity(@Nullable RunOwnerProvider provider) {
        PropertyChecker checker = new PropertyChecker();
        if (provider != null) {
            checker.report(
                    PROPERTY,
                    "is set, but the application also has the RunOwnerProvider "
                            + provider.getClass().getName() + ". Remove one of them");
        }
        if (!ClassUtils.isPresent("org.springframework.security.core.context.SecurityContextHolder", null)) {
            checker.report(
                    PROPERTY,
                    "is authenticated-user, but Spring Security is missing. Add"
                            + " org.springframework.boot:spring-boot-starter-security, or remove the property and"
                            + " declare a bean of RunOwnerProvider");
        }
        checker.requireNoProblems();
    }

    // No other bean needs it, so an application with lazy beans would never create it.
    @Bean
    @Lazy(false)
    @ConditionalOnProperty(PROPERTY)
    SecurityFilterCheck guardianSecurityFilterCheck(
            ListableBeanFactory beans, FilterRegistrationBean<GuardianFilter> guardianFilter) {
        return new SecurityFilterCheck(beans, guardianFilter);
    }
}
