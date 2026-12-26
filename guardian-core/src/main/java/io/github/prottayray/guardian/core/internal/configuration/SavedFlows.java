package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Consumer;

/** Gets the saved flows back, together with their versions. */
record SavedFlows(ConfigurationBackup backup, LoadedVersions versions) {

    /** Uses the saved flows, and says which ones they were. Empty when there are none that can be used. */
    // Whatever is wrong with them, guardian-server can still answer the next attempt.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    Optional<UsedBackup> use(Consumer<FlowSettings> user) {
        Optional<SavedConfiguration> saved = backup.load();
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        try {
            user.accept(unpack(saved.get()));
            return Optional.of(new UsedBackup(backup.place(), saved.get().savedAt()));
        } catch (IOException | JsonException | RuntimeException exception) {
            backup.reportUnusable(exception);
            return Optional.empty();
        }
    }

    private FlowSettings unpack(SavedConfiguration saved) throws IOException, JsonException {
        for (String version : saved.versions()) {
            versions.add(PackedJson.unpack(version));
        }
        return new SettingsReader(null, versions::has).read(saved.settings());
    }
}
