package io.github.prottayray.guardian.core.internal.configuration;

import java.io.IOException;
import java.time.Clock;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Saves each complete configuration, and tries again later when this fails. */
final class ConfigurationBackup {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationBackup.class);

    private final @Nullable ConfigurationStore store;
    private final Clock clock;
    private @Nullable String savedSnapshotId;
    private boolean failed;
    private @Nullable String reportedProblem;

    ConfigurationBackup(@Nullable ConfigurationStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Saves a configuration when all of its versions are there, unless it is saved already. */
    void save(@Nullable FlowSettings settings, LoadedVersions versions) {
        if (store == null || settings == null || !versions.hasAll(settings.allVersions())) {
            return;
        }
        String snapshotId = settings.delivered().snapshotId();
        if (snapshotId.equals(savedSnapshotId)) {
            return;
        }
        try {
            store.save(new SavedConfiguration(
                    settings.delivered(), versions.packed(settings.allVersions()), clock.instant()));
            savedSnapshotId = snapshotId;
            failed = false;
        } catch (IOException exception) {
            if (!failed) {
                failed = true;
                LOG.warn(
                        "The Guardian configuration cannot be saved in {}, so this application cannot start while"
                                + " guardian-server is down or refuses its credential. Guardian tries again. Check that this place exists and"
                                + " can be written",
                        store,
                        exception);
            }
        }
    }

    /** Where the configuration is saved, for the log. */
    String place() {
        return String.valueOf(store);
    }

    /** Loads what was saved. Empty when there is nothing that can be used. */
    Optional<SavedConfiguration> load() {
        if (store == null) {
            return Optional.empty();
        }
        try {
            return store.load();
        } catch (IOException exception) {
            reportUnusable(exception);
            return Optional.empty();
        }
    }

    // The start tries it several times.
    void reportUnusable(Exception problem) {
        String text = String.valueOf(problem.getMessage());
        if (!text.equals(reportedProblem)) {
            reportedProblem = text;
            LOG.warn("The saved configuration in {} cannot be used. {}", store, text);
        }
    }
}
