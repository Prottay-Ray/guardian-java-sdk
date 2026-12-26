package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;

/** Connections to a {@link FakeGuardianServer}. */
public final class Connections {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private Connections() {}

    public static ConfigurationClient clientOf(FakeGuardianServer server) {
        return clientOf(server, FakeGuardianServer.SECRET, Clock.systemUTC());
    }

    static ConfigurationClient clientOf(FakeGuardianServer server, String secret, Clock clock) {
        return clientOf(server, secret, clock, TIMEOUT);
    }

    static ConfigurationClient clientOf(FakeGuardianServer server, String secret, Clock clock, Duration timeout) {
        ServerConnection connection = new ServerConnection(
                URI.create(server.url()),
                FakeGuardianServer.SERVICE_NAME,
                FakeGuardianServer.CREDENTIAL_ID,
                CredentialSecret.parse(secret).orElseThrow(),
                "team-a",
                "instance-1");
        return new ConfigurationClient(connection, timeout, clock);
    }
}
