package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;
import java.util.Optional;

/** Provides the configuration for requests. Nothing here ever waits. */
public interface ConfigurationSource {

    /** The configuration to use now. Empty until the first load succeeded. */
    Optional<Configuration> current();

    /**
     * When this instance asked guardian-server for the settings that it uses. {@link Instant#MIN} when it has saved ones,
     * because nobody knows whether they were up to date.
     */
    Instant askedAt();

    /** Asks for changes earlier than planned, because something is missing. */
    void refreshSoon();

    /**
     * Tells that a run has a version that still waits here, so another instance has heard already that it has started.
     *
     * @param snapshotId the settings in which it waits. Each of them leads to one refresh at most
     */
    void versionStartedElsewhere(String snapshotId);
}
