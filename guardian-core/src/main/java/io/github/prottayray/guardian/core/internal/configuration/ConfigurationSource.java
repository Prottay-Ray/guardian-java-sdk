package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;
import java.util.Optional;

/** Provides the configuration for requests. Nothing here ever waits. */
public interface ConfigurationSource {

    /** The configuration to use now. Empty until the first load succeeded. */
    Optional<Configuration> current();

    /**
     * Whether this instance knows every version that a run can have. New runs use a version a minute after it was
     * published, so this is so when guardian-server was asked shortly before.
     */
    boolean knowsAllVersions(Instant now);

    /** Asks for changes earlier than planned, because something is missing. */
    void refreshSoon();
}
