package io.github.prottayray.guardian.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class InvalidPropertiesFailureAnalyzer extends AbstractFailureAnalyzer<InvalidPropertiesException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidPropertiesException cause) {
        return new FailureAnalysis(
                "Guardian cannot start with these properties:" + System.lineSeparator() + System.lineSeparator()
                        + cause.getMessage(),
                "Correct the properties. Tests need none of them with guardian-spring-boot-starter-test. To run without Guardian, set guardian.enabled=false.",
                cause);
    }
}
