package io.github.prottayray.guardian.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class InvalidPropertiesFailureAnalyzer extends AbstractFailureAnalyzer<InvalidPropertiesException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidPropertiesException cause) {
        return new FailureAnalysis(
                "Guardian cannot start with these properties:" + System.lineSeparator() + System.lineSeparator()
                        + cause.getMessage(),
                "Correct the properties. To run without Guardian, for example in a test, set guardian.enabled=false.",
                cause);
    }
}
