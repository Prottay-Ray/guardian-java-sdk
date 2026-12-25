package io.github.prottayray.guardian.spring.boot;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * The properties of Guardian. {@link GuardianSettings} checks them.
 *
 * @param enabled Whether Guardian is active. Without it, no request is checked and guardian-server is not needed.
 * @param serverUrl Base URL of guardian-server, such as https://guardian.example.com.
 * @param serviceName Name of this service in the Guardian console. Defaults to spring.application.name.
 * @param credentialId ID of the credential that was created for this service and environment.
 * @param credentialSecret Secret of the credential. Keep it out of files in version control.
 * @param audienceId Audience of this instance, for teams that share an environment. Production ignores it.
 * @param instanceId Name of this instance in diagnostic information. Defaults to the host name and a random suffix.
 * @param keys Keys that protect the cookies, by their ID. Each one is 32 random bytes in Base64. All services of a flow
 *     need the same keys, and each environment its own. Keep them out of files in version control.
 * @param activeKeyId ID of the key for new cookies. Only needed when there is more than one key.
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
        @DefaultValue Map<String, String> keys,
        @Nullable String activeKeyId,
        @DefaultValue Cookie cookie,
        @DefaultValue Body body,
        @DefaultValue Configuration configuration) {

    /**
     * The cookies that carry the runs of flows.
     *
     * @param domain Domain whose hosts share the cookies, such as example.com. Without it, only the host that set a
     *     cookie receives it, and all services of a flow must be reachable under the same host name.
     * @param secure Whether browsers send the cookies only over HTTPS. Set it to false only for development over plain
     *     HTTP.
     * @param maxTotalSize How large all cookies of Guardian can be together.
     * @param maxRequestHeadersSize How large all headers of a request can get through a cookie of Guardian. Keep it
     *     below the limit of the web server, which is 8 KB for Tomcat.
     */
    record Cookie(
            @Nullable String domain,
            @DefaultValue("true") boolean secure,
            @DefaultValue("4KB") DataSize maxTotalSize,
            @DefaultValue("7KB") DataSize maxRequestHeadersSize) {}

    /**
     * How much of a body is kept in memory.
     *
     * @param maxRequestSize The largest request body that an expression can read. An enforced flow answers a larger one
     *     with status 413.
     * @param maxResponseSize How much of a response is held back until it is clear whether the stage is done. A larger
     *     response is sent earlier.
     */
    record Body(
            @DefaultValue("256KB") DataSize maxRequestSize,
            @DefaultValue("256KB") DataSize maxResponseSize) {}

    /**
     * How the configuration is loaded.
     *
     * @param required Whether the application needs a configuration to start. If false, requests are not checked
     *     until the first one is loaded.
     * @param refreshInterval How often to ask for changes. At most 30 seconds, because new versions take effect
     *     60 seconds after they were published.
     * @param requestTimeout How long to wait for a complete answer of guardian-server.
     * @param startupTimeout How long to try again at startup when guardian-server cannot be reached.
     * @param file Where to save the last configuration, so that the application can start while guardian-server is
     *     down. In a container, it has to be on a volume that survives a restart.
     */
    record Configuration(
            @DefaultValue("true") boolean required,
            @DefaultValue("30s") Duration refreshInterval,
            @DefaultValue("5s") Duration requestTimeout,
            @DefaultValue("30s") Duration startupTimeout,
            @Nullable Path file) {}

    /** Without the secret and the keys, so that it cannot get into a log. */
    @Override
    public String toString() {
        return "GuardianProperties[serverUrl=" + serverUrl + ", serviceName=" + serviceName + ", credentialId="
                + credentialId + "]";
    }
}
