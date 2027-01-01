package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;

/*
 * Stops the test when an expression in a file does not compile. A real application goes on without the flow, but a test
 * would then check nothing.
 */
final class FlowFileReport implements ApplicationListener<ContextRefreshedEvent> {

    private final BeanFactory beans;

    FlowFileReport(BeanFactory beans) {
        this.beans = beans;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        beans.getBean(ConfigurationRefresher.class).current().stream()
                .flatMap(configuration -> configuration.unusableVersions().stream())
                .findFirst()
                .ifPresent(version -> {
                    throw beans.getBean(FlowFiles.class)
                            .invalid(version.flowId(), version.problem().text());
                });
    }
}
