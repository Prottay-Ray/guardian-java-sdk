package io.github.prottayray.guardian.core.internal.configuration;

import java.util.Optional;

/** Provides the configuration for requests. Nothing here ever waits. */
public interface ConfigurationSource {

    /** The configuration to use now. Empty until the first load succeeded. */
    Optional<Configuration> current();

    /** Asks for changes earlier than planned, because something is missing. */
    void refreshSoon();
}
