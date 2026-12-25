package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class ConfigurationLoadFailureAnalyzer extends AbstractFailureAnalyzer<ConfigurationStartupException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, ConfigurationStartupException cause) {
        return new FailureAnalysis(
                cause.getMessage(),
                actionFor(cause.getReason())
                        + " For development without guardian-server, set guardian.configuration.required=false."
                        + " Requests are then not checked until a configuration can be loaded.",
                cause);
    }

    private static String actionFor(Reason reason) {
        return switch (reason) {
            case UNREACHABLE, TIMEOUT ->
                "Check that guardian-server is running, that guardian.server-url is its address, and that this"
                        + " application can reach it.";
            case UNAVAILABLE, SETTINGS_CHANGED ->
                "Look at the log of guardian-server, and start the application again.";
            case REJECTED ->
                "Check guardian.service-name, guardian.credential-id and guardian.credential-secret. The service, the"
                        + " credential and the environment must be active, the clocks of both computers must be right,"
                        + " and the allowed networks of the service must include this application. The log of guardian-server says which of them is the reason.";
            case WRONG_ADDRESS ->
                "Set guardian.server-url to the address of guardian-server. The console has another address.";
            case UNSUPPORTED_CONTRACT -> "Use the same version of guardian-server and of this SDK.";
            case INVALID_ANSWER ->
                "Use the same version of guardian-server and of this SDK, and check that no proxy changes the answer.";
        };
    }
}
