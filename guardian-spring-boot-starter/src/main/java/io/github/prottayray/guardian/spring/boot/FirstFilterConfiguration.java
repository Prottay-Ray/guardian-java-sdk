package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.spring.internal.FirstFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
class FirstFilterConfiguration {

    @Bean
    FilterRegistrationBean<FirstFilter> guardianFirstFilter(LimitedLog log) {
        FilterRegistrationBean<FirstFilter> registration = new FilterRegistrationBean<>(new FirstFilter(log));
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
