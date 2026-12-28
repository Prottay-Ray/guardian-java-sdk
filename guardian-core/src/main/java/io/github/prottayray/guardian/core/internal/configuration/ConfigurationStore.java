package io.github.prottayray.guardian.core.internal.configuration;

import java.io.IOException;
import java.util.Optional;

// Keeps the last configuration, so that an application can start when guardian-server gives it none.
public interface ConfigurationStore {

    void save(SavedConfiguration configuration) throws IOException;

    // Throws when it cannot be read or somebody changed it. The message says which.
    Optional<SavedConfiguration> load() throws IOException;

    // Where the configuration is, for the log.
    @Override
    String toString();
}
