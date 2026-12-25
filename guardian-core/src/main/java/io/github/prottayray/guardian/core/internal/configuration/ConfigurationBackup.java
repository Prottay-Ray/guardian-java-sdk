package io.github.prottayray.guardian.core.internal.configuration;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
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

    ConfigurationBackup(@Nullable ConfigurationStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Saves a configuration, unless it is saved already. All of its versions have to be there. */
    void save(FlowSettings settings, LoadedVersions versions) {
        String snapshotId = settings.delivered().snapshotId();
        if (store == null || snapshotId.equals(savedSnapshotId)) {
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
                                + " guardian-server is down. Guardian tries again. Check that this place exists and"
                                + " can be written",
                        store,
                        exception);
            }
        }
    }

    /** Loads what was saved, and reports its age. Empty when there is nothing that can be used. */
    Optional<SavedConfiguration> load() {
        if (store == null) {
            return Optional.empty();
        }
        try {
            Optional<SavedConfiguration> saved = store.load();
            saved.ifPresent(configuration -> LOG.warn(
                    "Guardian uses the configuration that was saved in {} at {}, {} hours ago. Changes since then are"
                            + " missing until guardian-server answers",
                    store,
                    configuration.savedAt(),
                    Duration.between(configuration.savedAt(), clock.instant()).toHours()));
            return saved;
        } catch (IOException exception) {
            reportUnusable(exception);
            return Optional.empty();
        }
    }

    void reportUnusable(Exception problem) {
        LOG.warn("The saved configuration in {} cannot be used. {}", store, problem.getMessage());
    }
}
