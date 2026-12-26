package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.spring.internal.handlers.HandlerSearch;
import jakarta.servlet.ServletContext;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.DispatcherServlet;

/** Finds the handlers of the application for the report to guardian-server, when it uses Spring MVC. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(DispatcherServlet.class)
class ReportConfiguration {

    @Bean
    HandlerSearch guardianHandlerSearch(ConfigurableListableBeanFactory beans, ServletContext servletContext) {
        return new HandlerSearch(beans, servletContext);
    }
}
