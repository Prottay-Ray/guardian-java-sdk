package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** Loads configurations and holds the current one. Only one thread may load, and all others can read. */
final class ConfigurationLoader {

    private static final int MAX_ATTEMPTS = 3;

    private final ConfigurationDelivery delivery;
    private final LoadedVersions versions;
    private final ConfigurationCompiler compiler;
    private final ConfigurationBackup backup;
    private final SavedFlows saved;
    private final ConfigurationReport report;
    private volatile @Nullable Configuration current;
    private volatile Consumer<Configuration> listener = configuration -> {};
    // Only used by the thread that loads.
    private @Nullable FlowSettings settings;
    // False for saved settings. Another version of the SDK may have saved them, and read them differently.
    private boolean isFromServer;
    // The settings for which guardian-server knows, or gets told, that this instance has all versions.
    private String confirmedSnapshotId = "";
    // Not at the start, when many instances can keep guardian-server busy, and nobody has changed anything.
    private boolean hasChanged;

    ConfigurationLoader(
            ConfigurationDelivery delivery,
            List<ConfigurationStore> stores,
            boolean hasServerSideStorage,
            Set<Long> monitoredFlows,
            Clock clock) {
        this.delivery = delivery;
        this.versions = new LoadedVersions(delivery.serviceName());
        this.compiler = new ConfigurationCompiler(monitoredFlows);
        this.backup = new ConfigurationBackup(stores, clock);
        this.saved = new SavedFlows(backup, versions);
        this.report = new ConfigurationReport(hasServerSideStorage, monitoredFlows);
    }

    Optional<Configuration> current() {
        return Optional.ofNullable(current);
    }

    void tell(Consumer<Configuration> newListener) {
        listener = newListener;
    }

    /** Lets go of the connections to guardian-server until the next load. */
    void disconnect() {
        delivery.disconnect();
    }

    /**
     * Asks guardian-server for new settings, and loads the versions that new runs need now or soon. Older ones can be
     * missing afterwards.
     */
    void load() throws ConfigurationLoadException {
        boolean isUpToDate = false;
        for (int attempt = 0; attempt < MAX_ATTEMPTS && !isUpToDate; attempt++) {
            FlowSettings used = settings;
            boolean isComplete = used != null && isFromServer && versions.hasAll(used.allVersions());
            Optional<DeliveredSettings> delivered =
                    delivery.loadSettings(isComplete ? used.delivered().snapshotId() : null);
            if (delivered.isEmpty()) {
                confirmedSnapshotId = Objects.requireNonNull(used).delivered().snapshotId();
            }
            isUpToDate = delivered.isEmpty() || use(delivered.get());
        }
        if (!isUpToDate) {
            throw new ConfigurationLoadException(
                    Reason.SETTINGS_CHANGED,
                    "guardian-server did not deliver all versions that its settings name, " + MAX_ATTEMPTS
                            + " times in a row. This can happen when several flows are published at the same time");
        }
        backup.save(settings, versions);
    }

    /** Loads the versions that only runs in progress still need. */
    void loadOlderVersions() throws ConfigurationLoadException {
        FlowSettings used = settings;
        if (used == null || versions.hasAll(used.allVersions())) {
            return;
        }
        try {
            versions.load(delivery, used.allVersions());
        } catch (JsonException exception) {
            throw invalid(exception);
        }
        activate(used);
        // When one is still missing, the settings have changed, and the next refresh loads them again.
        backup.save(settings, versions);
    }

    /**
     * Whether to ask once more at once. guardian-server only learns from the next request that this instance has all
     * versions or a new mode. A version waits for that, and so does whoever changed something. True only once for the
     * same settings, because a proxy can keep them from ever being confirmed.
     */
    boolean hasToConfirm() {
        FlowSettings used = settings;
        if (used == null || !(hasChanged || used.hasWaitingVersion()) || !versions.hasAll(used.allVersions())) {
            return false;
        }
        String snapshotId = used.delivered().snapshotId();
        boolean isNew = !snapshotId.equals(confirmedSnapshotId);
        confirmedSnapshotId = snapshotId;
        return isNew;
    }

    /** Uses the saved configuration, and says which one it was. Empty when there is none that can be used. */
    Optional<UsedBackup> loadSaved() {
        return saved.use(this::activate);
    }

    /** Returns false when the settings have changed since they were delivered. */
    private boolean use(DeliveredSettings delivered) throws ConfigurationLoadException {
        try {
            FlowSettings loaded = saved.read(delivered, settings);
            List<UUID> needed = loaded.versionsToLoadFirst();
            versions.load(delivery, needed);
            if (!versions.hasAll(needed)) {
                return false;
            }
            if (settings == null || !settings.delivered().snapshotId().equals(delivered.snapshotId())) {
                // Also when the same settings come back later, for example after a publication was cancelled.
                confirmedSnapshotId = "";
                hasChanged = settings != null;
            }
            // When new runs would have none, an older one can go on. One that is missing comes with the next refresh.
            versions.load(delivery, versions.insteadOfUnusable(loaded.flows()));
            activate(loaded);
            isFromServer = true;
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
        listener.accept(compiled);
    }

    private static ConfigurationLoadException invalid(JsonException exception) {
        return new ConfigurationLoadException(
                Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
    }
}
