package io.github.prottayray.guardian.spring.boot;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The properties of Guardian. {@link ConnectionFactory} checks them.
 *
 * @param enabled Whether Guardian is active. Without it, no request is checked and guardian-server is not needed.
 * @param serverUrl Base URL of guardian-server, such as https://guardian.example.com.
 * @param serviceName Name of this service in the Guardian console. Defaults to spring.application.name.
 * @param credentialId ID of the credential that was created for this service and environment.
 * @param credentialSecret Secret of the credential. Keep it out of files in version control.
 * @param audienceId Audience of this instance, for teams that share an environment. Production ignores it.
 * @param instanceId Name of this instance in diagnostic information. Defaults to the host name and a random suffix.
 */
@ConfigurationProperties("guardian")
record GuardianProperties(
        @DefaultValue("true") boolean enabled,
        @Nullable String serverUrl,
        @Nullable String serviceName,
        @Nullable String credentialId,
        @Nullable String credentialSecret,
        @Nullable String audienceId,
        @Nullable String instanceId,
        @DefaultValue Configuration configuration) {

    /**
     * How the configuration is loaded.
     *
     * @param required Whether the application needs a configuration to start. If false, requests are not checked
     *     until the first one is loaded.
     * @param refreshInterval How often to ask for changes. At most 30 seconds, because new versions take effect
     *     60 seconds after they were published.
     * @param requestTimeout How long to wait for a complete answer of guardian-server.
     * @param startupTimeout How long to try again at startup when guardian-server cannot be reached.
     */
    record Configuration(
            @DefaultValue("true") boolean required,
            @DefaultValue("30s") Duration refreshInterval,
            @DefaultValue("5s") Duration requestTimeout,
            @DefaultValue("30s") Duration startupTimeout) {}

    /** Without the secret, so that it cannot get into a log. */
    @Override
    public String toString() {
        return "GuardianProperties[serverUrl=" + serverUrl + ", serviceName=" + serviceName + ", credentialId="
                + credentialId + "]";
    }
}
