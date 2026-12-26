package io.github.prottayray.guardian.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class ConfigurationLoadFailureAnalyzer extends AbstractFailureAnalyzer<ConfigurationStartupException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, ConfigurationStartupException cause) {
        return new FailureAnalysis(
                cause.getMessage(),
                cause.getReason().advice()
                        + " For development without guardian-server, set guardian.configuration.required=false."
                        + " Requests are then not checked until a configuration can be loaded.",
                cause);
    }
}
