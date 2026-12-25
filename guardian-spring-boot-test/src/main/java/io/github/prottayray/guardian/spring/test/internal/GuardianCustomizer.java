package io.github.prottayray.guardian.spring.test.internal;

import java.util.List;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.MergedContextConfiguration;

/**
 * Lets an application start without guardian-server. Spring reuses an application context for tests whose customizers are
 * equal, so tests with the same files share one.
 *
 * @param files where the flows are, empty for none
 */
record GuardianCustomizer(List<String> files) implements ContextCustomizer {

    @Override
    public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration configuration) {
        TestProperties properties = TestProperties.create(context.getEnvironment());
        context.getEnvironment().getPropertySources().addFirst(properties.toSource());
        context.addBeanFactoryPostProcessor(new GuardianBeans(files, context, properties.keyRing()));
    }
}
