package io.github.prottayray.guardian.spring.boot;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;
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
 * @param monitoredFlows IDs of flows that this application never enforces, whatever the console says. They are then
 *     checked and reported as in MONITOR. For an emergency, when a flow blocks requests that it should not.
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
        @DefaultValue Set<Long> monitoredFlows,
        @DefaultValue Run run,
        @DefaultValue Cookie cookie,
        @DefaultValue Body body,
        @DefaultValue Configuration configuration,
        @DefaultValue Redis redis) {

    /**
     * The runs of flows.
     *
     * @param owner To whom a run belongs, so that a stolen cookie is worthless for anybody else. authenticated-user is
     *     the user whom Spring Security has signed in. Without it, a run belongs to everybody who has its cookie, or to
     *     the user whom a RunOwnerProvider returns. All services of a flow need the same setting.
     */
    record Run(@Nullable Owner owner) {}

    /** Who can own a run. */
    enum Owner {
        /** The user whom Spring Security has signed in. */
        AUTHENTICATED_USER
    }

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
     * @param startupTimeout How long to try again at startup when guardian-server cannot be reached. With
     *     saved flows, 10 seconds at most.
     * @param file Where to save the last configuration, so that the application can start while guardian-server is
     *     down. The Redis of Guardian gets a copy too. In a container, the file only survives a restart on a volume.
     */
    record Configuration(
            @DefaultValue("true") boolean required,
            @DefaultValue("30s") Duration refreshInterval,
            @DefaultValue("5s") Duration requestTimeout,
            @DefaultValue("30s") Duration startupTimeout,
            @Nullable Path file) {}

    /**
     * The Redis for runs that are kept with server-side storage. All services of a flow share it. The names are the same as
     * below spring.data.redis, but Guardian never uses the Redis of the application on its own. It needs the dependency
     * io.lettuce:lettuce-core.
     *
     * @param url Address with everything in it, such as rediss://user:password@redis.example.com:6379. Replaces host,
     *     port, database, username, password and sentinel.
     * @param host Host of Redis.
     * @param port Port of Redis.
     * @param database Number of the database.
     * @param username User of Redis, when it has one.
     * @param password Password of Redis. Keep it out of files in version control.
     * @param ssl Encrypted connections.
     * @param sentinel Finds the current primary with Redis Sentinel, instead of a host.
     * @param connectTimeout How long to wait for a connection. No request waits for it.
     * @param timeout How long a request waits for one answer.
     * @param maxContextSize How large the context of a run in Redis can be, as JSON.
     */
    record Redis(
            @Nullable String url,
            @Nullable String host,
            @DefaultValue("6379") int port,
            @DefaultValue("0") int database,
            @Nullable String username,
            @Nullable String password,
            @DefaultValue Ssl ssl,
            @DefaultValue Sentinel sentinel,
            @DefaultValue("1s") Duration connectTimeout,
            @DefaultValue("200ms") Duration timeout,
            @DefaultValue("16KB") DataSize maxContextSize) {

        boolean isConfigured() {
            return StringUtils.hasText(url) || StringUtils.hasText(host) || StringUtils.hasText(sentinel.master());
        }

        /** Without the password, so that it cannot get into a log. */
        @Override
        public String toString() {
            return "Redis[host=" + host + ", port=" + port + "]";
        }
    }

    /**
     * Encrypted connections to Redis.
     *
     * @param enabled Whether to use TLS. A url that begins with rediss does so too, and so does a bundle.
     * @param bundle Name of an SSL bundle of Spring Boot, for own certificates.
     */
    record Ssl(
            @DefaultValue("false") boolean enabled,
            @Nullable String bundle) {

        boolean isEnabled() {
            return enabled || StringUtils.hasText(bundle);
        }
    }

    /**
     * Redis Sentinel.
     *
     * @param master Name of the primary.
     * @param nodes Hosts and ports of the Sentinels, separated by commas.
     * @param username User of the Sentinels, when they have one.
     * @param password Password of the Sentinels. Keep it out of files in version control.
     */
    record Sentinel(
            @Nullable String master,
            @DefaultValue List<String> nodes,
            @Nullable String username,
            @Nullable String password) {

        /** Without the password, so that it cannot get into a log. */
        @Override
        public String toString() {
            return "Sentinel[master=" + master + ", nodes=" + nodes + "]";
        }
    }

    /** Without the secret and the keys, so that it cannot get into a log. */
    @Override
    public String toString() {
        return "GuardianProperties[serverUrl=" + serverUrl + ", serviceName=" + serviceName + ", credentialId="
                + credentialId + "]";
    }
}
