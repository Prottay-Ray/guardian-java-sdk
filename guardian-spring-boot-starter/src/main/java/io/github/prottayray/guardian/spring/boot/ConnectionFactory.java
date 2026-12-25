package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.CredentialSecret;
import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

/** Turns the properties into a connection, or says everything that is wrong with them. */
final class ConnectionFactory {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectionFactory.class);
    // An address in this form never reaches another computer.
    private static final Pattern THIS_COMPUTER = Pattern.compile("localhost|127\\.[0-9.]+|\\[::1]");
    private static final Duration LONGEST_REFRESH_INTERVAL = Duration.ofSeconds(30);
    private static final Duration SHORTEST_REFRESH_INTERVAL = Duration.ofSeconds(1);

    private final GuardianProperties properties;
    private final PropertyChecker checker;

    private ConnectionFactory(GuardianProperties properties, PropertyChecker checker) {
        this.properties = properties;
        this.checker = checker;
    }

    /**
     * Creates the connection.
     *
     * @param checker knows the problems of all other properties
     * @param applicationName {@code spring.application.name}, the default for the name of the service
     * @throws InvalidPropertiesException with all problems at once
     */
    static ServerConnection create(
            GuardianProperties properties, PropertyChecker checker, @Nullable String applicationName) {
        return new ConnectionFactory(properties, checker).create(applicationName);
    }

    private ServerConnection create(@Nullable String applicationName) {
        URI serverUrl = serverUrl();
        String serviceName = serviceName(applicationName);
        String credentialId = checker.identifier(
                "guardian.credential-id",
                checker.required(
                        "guardian.credential-id",
                        properties.credentialId(),
                        "The Guardian console shows it with the credentials of the service"));
        CredentialSecret secret = credentialSecret();
        String audienceId = checker.identifier("guardian.audience-id", properties.audienceId());
        String instanceId = checker.identifier("guardian.instance-id", properties.instanceId());
        checkDurations(properties.configuration());
        checker.requireNoProblems();
        warnAboutPlainHttp(serverUrl);
        return new ServerConnection(
                serverUrl,
                serviceName,
                credentialId,
                secret,
                audienceId,
                Objects.requireNonNullElseGet(instanceId, DefaultInstanceId::create));
    }

    private @Nullable URI serverUrl() {
        String name = "guardian.server-url";
        String text = checker.required(
                name,
                properties.serverUrl(),
                "Set it to the address of guardian-server, such as https://guardian.example.com");
        if (text == null) {
            return null;
        }
        Optional<URI> url = parseUrl(StringUtils.trimTrailingCharacter(text, '/'));
        if (url.isEmpty()) {
            // The value is not repeated, because it could contain a password.
            checker.report(
                    name,
                    "is not valid. It must start with http:// or https:// and have a host, without a user, a query or"
                            + " a fragment");
        }
        return url.orElse(null);
    }

    // The signature protects the request, but nothing protects the answer.
    private static void warnAboutPlainHttp(URI serverUrl) {
        if ("http".equalsIgnoreCase(serverUrl.getScheme())
                && !THIS_COMPUTER.matcher(serverUrl.getHost()).matches()) {
            LOG.warn("guardian.server-url uses http. Someone in the network could change the flows on their way here."
                    + " Use https");
        }
    }

    private static Optional<URI> parseUrl(String text) {
        try {
            URI url = new URI(text);
            boolean isHttp = "https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme());
            boolean isOnlyAddress =
                    url.getRawUserInfo() == null && url.getRawQuery() == null && url.getRawFragment() == null;
            return isHttp && url.getHost() != null && isOnlyAddress ? Optional.of(url) : Optional.empty();
        } catch (URISyntaxException exception) {
            return Optional.empty();
        }
    }

    private @Nullable String serviceName(@Nullable String applicationName) {
        String name = "guardian.service-name";
        if (StringUtils.hasText(properties.serviceName())) {
            return checker.identifier(name, properties.serviceName());
        }
        String value = checker.required(
                name, applicationName, "Set it, or spring.application.name, to the name of the service in the console");
        return checker.identifier("spring.application.name, the default of " + name + ",", value);
    }

    private @Nullable CredentialSecret credentialSecret() {
        String name = "guardian.credential-secret";
        String text = checker.required(
                name,
                properties.credentialSecret(),
                "Set the environment variable GUARDIAN_CREDENTIAL_SECRET, or this property. The Guardian console shows it once, when an administrator creates a credential");
        if (text == null) {
            return null;
        }
        Optional<CredentialSecret> secret = CredentialSecret.parse(text);
        if (secret.isEmpty()) {
            checker.report(name, "is not a secret of Guardian. It has 43 characters, exactly as the console showed it");
        }
        return secret.orElse(null);
    }

    private void checkDurations(GuardianProperties.Configuration configuration) {
        Duration interval = configuration.refreshInterval();
        if (interval.compareTo(SHORTEST_REFRESH_INTERVAL) < 0 || interval.compareTo(LONGEST_REFRESH_INTERVAL) > 0) {
            checker.report("guardian.configuration.refresh-interval", "must be between 1s and 30s");
        }
        if (configuration.requestTimeout().compareTo(Duration.ZERO) <= 0) {
            checker.report("guardian.configuration.request-timeout", "must be longer than 0s");
        }
        if (configuration.startupTimeout().isNegative()) {
            checker.report("guardian.configuration.startup-timeout", "must not be negative");
        }
    }
}
