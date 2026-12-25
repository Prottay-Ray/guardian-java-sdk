package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.spring.internal.FirstFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Sets up the filter that is outside of all others. */
@Configuration(proxyBeanMethods = false)
class FirstFilterConfiguration {

    @Bean
    FilterRegistrationBean<FirstFilter> guardianFirstFilter() {
        FilterRegistrationBean<FirstFilter> registration = new FilterRegistrationBean<>(new FirstFilter());
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
