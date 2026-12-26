package io.github.prottayray.guardian.core.internal.configuration;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Saves each complete configuration in every place, and tries again later when this fails. */
final class ConfigurationBackup {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationBackup.class);

    private final List<Place> places;
    private final Clock clock;
    private boolean saidThatEnvironmentsDiffer;

    /**
     * Creates it.
     *
     * @param stores in the order in which they are read
     */
    ConfigurationBackup(List<ConfigurationStore> stores, Clock clock) {
        this.places = stores.stream().map(Place::new).toList();
        this.clock = clock;
    }

    /** Saves a configuration when all of its versions are there, wherever it is not saved already. */
    void save(@Nullable FlowSettings settings, LoadedVersions versions) {
        if (settings == null || !versions.hasAll(settings.allVersions())) {
            return;
        }
        List<Place> outdated =
                places.stream().filter(place -> !place.has(settings)).toList();
        if (!outdated.isEmpty()) {
            SavedConfiguration configuration = new SavedConfiguration(
                    settings.delivered(), versions.packed(settings.allVersions()), clock.instant(), true);
            outdated.forEach(place -> place.save(configuration));
        }
    }

    /**
     * Loads what was saved, the newest first. Empty when there is nothing, or when nobody can know which environment is
     * the one of this application.
     */
    List<Copy> load() {
        List<Copy> copies = new ArrayList<>();
        places.forEach(place -> place.load(copies));
        Set<Object> certain = environmentsOf(copies.stream()
                .filter(copy -> copy.saved().isOfThisCredential())
                .toList());
        if (certain.isEmpty() && environmentsOf(copies).size() > 1) {
            reportEnvironments(copies);
            return List.of();
        }
        return copies.stream()
                .filter(copy -> certain.isEmpty() || certain.contains(copy.environmentId()))
                // The order of the places stays when two of them were saved at the same time.
                .sorted(Comparator.comparing((Copy copy) -> copy.saved().savedAt())
                        .reversed())
                .toList();
    }

    private static Set<Object> environmentsOf(List<Copy> copies) {
        return copies.stream().map(Copy::environmentId).collect(Collectors.toSet());
    }

    private void reportEnvironments(List<Copy> copies) {
        if (!saidThatEnvironmentsDiffer) {
            saidThatEnvironmentsDiffer = true;
            LOG.error(
                    "The saved flows are from different environments: {}. This application has a new credential, so"
                            + " Guardian cannot know which of them is right, and uses none. Remove those that are wrong, and"
                            + " use different keys in each environment",
                    copies.stream()
                            .map(copy -> copy.saved().environmentName() + " in " + copy.place())
                            .collect(Collectors.joining(", ")));
        }
    }

    /** One of the places, and what is known about it. */
    private final class Place {

        private final ConfigurationStore store;
        private @Nullable String savedSnapshotId;
        private boolean hasFailed;
        private String reportedProblem = "";

        private Place(ConfigurationStore store) {
            this.store = store;
        }

        private boolean has(FlowSettings settings) {
            return settings.delivered().snapshotId().equals(savedSnapshotId);
        }

        private void save(SavedConfiguration configuration) {
            try {
                store.save(configuration);
                savedSnapshotId = configuration.settings().snapshotId();
                hasFailed = false;
            } catch (IOException exception) {
                if (!hasFailed) {
                    hasFailed = true;
                    LOG.warn(
                            "The Guardian configuration cannot be saved in {}, so {} while guardian-server is down or"
                                    + " refuses its credential. Guardian tries again. Check that this place exists and can"
                                    + " be written",
                            store,
                            places.size() == 1
                                    ? "this application cannot start"
                                    : "only the copy in the other place lets this application start",
                            exception);
                }
            }
        }

        private void load(List<Copy> copies) {
            try {
                store.load().ifPresent(saved -> copies.add(new Copy(store.toString(), saved, this::reportUnusable)));
            } catch (IOException exception) {
                reportUnusable(exception);
            }
        }

        // The start tries it several times.
        private void reportUnusable(Exception problem) {
            String text = String.valueOf(problem.getMessage());
            if (!text.equals(reportedProblem)) {
                reportedProblem = text;
                LOG.warn("The saved configuration in {} cannot be used. {}", store, text);
            }
        }
    }

    /**
     * A saved configuration.
     *
     * @param place where it is, for the log
     * @param problems hears why it cannot be used
     */
    record Copy(String place, SavedConfiguration saved, Problems problems) {

        private Object environmentId() {
            return saved.environmentId();
        }
    }

    /** Writes to the log why something cannot be used. */
    @FunctionalInterface
    interface Problems {
        void report(Exception problem);
    }
}
