package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;
import java.util.Optional;

// Nothing here ever waits.
public interface ConfigurationSource {

    // Empty until the first load succeeded.
    Optional<Configuration> current();

    /*
     * When this instance asked guardian-server for the settings that it uses. Instant.MIN when it has saved ones,
     * because nobody knows whether they were up to date.
     */
    Instant askedAt();

    void refreshSoon();

    /*
     * A run has a version that still waits here, so another instance has heard already that it has started. Each
     * snapshot leads to one refresh at most.
     */
    void versionStartedElsewhere(String snapshotId);
}
