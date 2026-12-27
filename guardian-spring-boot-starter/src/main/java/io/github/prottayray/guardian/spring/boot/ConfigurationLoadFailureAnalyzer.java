package io.github.prottayray.guardian.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class ConfigurationLoadFailureAnalyzer extends AbstractFailureAnalyzer<ConfigurationStartupException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, ConfigurationStartupException cause) {
        return new FailureAnalysis(
                cause.getMessage(),
                cause.advice()
                        + "\n\nOnly for development: with guardian.configuration.required=false, the application starts"
                        + " without flows. All requests then pass UNCHECKED until flows can be loaded.",
                cause);
    }
}
