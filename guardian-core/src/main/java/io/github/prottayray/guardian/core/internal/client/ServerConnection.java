package io.github.prottayray.guardian.core.internal.client;

import java.net.URI;
import org.jspecify.annotations.Nullable;

/**
 * Where guardian-server is, and as whom this application signs in.
 *
 * @param serverUrl base URL without a trailing slash
 * @param instanceId name of this instance, for diagnosis on the server
 */
public record ServerConnection(
        URI serverUrl,
        String serviceName,
        String credentialId,
        CredentialSecret credentialSecret,
        @Nullable String audienceId,
        String instanceId) {}
