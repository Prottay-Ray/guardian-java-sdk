package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.spring.test.GuardianFlows;
import java.util.List;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.TestContextAnnotationUtils;

/**
 * Prepares every application context of a test. Only the test framework of Spring reads the file
 * {@code spring.factories} that names this class, so nothing here can have an effect in a real application.
 */
public final class GuardianCustomizerFactory implements ContextCustomizerFactory {

    @Override
    public ContextCustomizer createContextCustomizer(
            Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        GuardianFlows flows = TestContextAnnotationUtils.findMergedAnnotation(testClass, GuardianFlows.class);
        return new GuardianCustomizer(flows == null ? List.of() : List.of(flows.value()));
    }
}
