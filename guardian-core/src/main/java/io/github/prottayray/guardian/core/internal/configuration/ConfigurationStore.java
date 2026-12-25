package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

/** Keeps the last configuration, so that an application can start while guardian-server is down. */
public interface ConfigurationStore {

    void save(ConfigurationDocument document, Instant now) throws IOException;

    /**
     * Returns what was saved last, or nothing when there is nothing.
     *
     * @throws IOException when it cannot be read or somebody changed it. The message says which
     */
    Optional<Saved> load() throws IOException;

    /** Shows where the configuration is, for the log. */
    @Override
    String toString();

    /** A configuration that was saved. */
    record Saved(ConfigurationDocument document, Instant savedAt) {}
}
