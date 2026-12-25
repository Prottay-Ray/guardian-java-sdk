package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Loads configurations and holds the current one. Only one thread may load, and all others can read. */
final class ConfigurationLoader {

    private static final int MAX_ATTEMPTS = 3;

    private final ConfigurationClient client;
    private final LoadedVersions versions;
    private final ConfigurationCompiler compiler;
    private final ConfigurationBackup backup;
    private final ConfigurationReport report;
    private volatile @Nullable Configuration current;
    // Only used by the thread that loads.
    private @Nullable FlowSettings settings;

    ConfigurationLoader(ConfigurationClient client, @Nullable ConfigurationStore store, boolean hasRedis, Clock clock) {
        this.client = client;
        this.versions = new LoadedVersions(client.serviceName());
        this.compiler = new ConfigurationCompiler(clock);
        this.backup = new ConfigurationBackup(store, clock);
        this.report = new ConfigurationReport(hasRedis);
    }

    Optional<Configuration> current() {
        return Optional.ofNullable(current);
    }

    /**
     * Asks guardian-server for new settings, and loads the versions that new runs need. Older ones can be missing
     * afterwards.
     */
    void load() throws ConfigurationLoadException {
        boolean isUpToDate = false;
        for (int attempt = 0; attempt < MAX_ATTEMPTS && !isUpToDate; attempt++) {
            FlowSettings used = settings;
            boolean isComplete = used != null && versions.hasAll(used.allVersions());
            Optional<DeliveredSettings> delivered =
                    client.loadSettings(isComplete ? used.delivered().snapshotId() : null);
            isUpToDate = delivered.isEmpty() || use(delivered.get());
        }
        if (!isUpToDate) {
            throw new ConfigurationLoadException(
                    Reason.SETTINGS_CHANGED,
                    "guardian-server did not deliver all versions that its settings name, " + MAX_ATTEMPTS
                            + " times in a row. This can happen when several flows are published at the same time");
        }
        saveIfComplete();
    }

    /** Loads the versions that only runs in progress still need. */
    void loadOlderVersions() throws ConfigurationLoadException {
        FlowSettings used = settings;
        if (used == null || versions.hasAll(used.allVersions())) {
            return;
        }
        try {
            versions.load(client, used.allVersions());
        } catch (JsonException exception) {
            throw invalid(exception);
        }
        activate(used);
        // When one is still missing, the settings have changed, and the next refresh loads them again.
        saveIfComplete();
    }

    /** Uses the saved configuration. Returns false when there is none that can be used. */
    boolean loadSaved() {
        Optional<SavedConfiguration> saved = backup.load();
        if (saved.isEmpty()) {
            return false;
        }
        try {
            for (String version : saved.get().versions()) {
                versions.add(PackedJson.unpack(version));
            }
            activate(FlowSettings.read(saved.get().settings()));
            return true;
        } catch (IOException | JsonException exception) {
            backup.reportUnusable(exception);
            return false;
        }
    }

    /** Returns false when the settings have changed since they were delivered. */
    private boolean use(DeliveredSettings delivered) throws ConfigurationLoadException {
        try {
            FlowSettings loaded = FlowSettings.read(delivered);
            List<Long> needed = loaded.versionsForNewRuns();
            versions.load(client, needed);
            if (!versions.hasAll(needed)) {
                return false;
            }
            activate(loaded);
            versions.keepOnly(loaded.allVersions());
            report.warnAboutClock(delivered.clockDifference());
            return true;
        } catch (JsonException exception) {
            throw invalid(exception);
        }
    }

    private void activate(FlowSettings loaded) {
        Configuration compiled = compiler.compile(loaded, versions, current);
        settings = loaded;
        current = compiled;
        report.report(compiled);
    }

    private void saveIfComplete() {
        FlowSettings used = settings;
        if (used != null && versions.hasAll(used.allVersions())) {
            backup.save(used, versions);
        }
    }

    private static ConfigurationLoadException invalid(JsonException exception) {
        return new ConfigurationLoadException(
                Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
    }
}
