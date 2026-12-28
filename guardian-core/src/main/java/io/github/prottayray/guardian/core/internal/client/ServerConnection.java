package io.github.prottayray.guardian.core.internal.client;

import java.net.URI;
import org.jspecify.annotations.Nullable;

// serverUrl has no slash at the end.
public record ServerConnection(
        URI serverUrl,
        String serviceName,
        String credentialId,
        CredentialSecret credentialSecret,
        @Nullable String audienceId,
        String instanceId) {}
