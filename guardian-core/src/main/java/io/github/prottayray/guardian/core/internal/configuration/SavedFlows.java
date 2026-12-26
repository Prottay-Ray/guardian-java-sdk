package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Consumer;

/** Gets the saved flows back, together with their versions. */
record SavedFlows(ConfigurationBackup backup, LoadedVersions versions) {

    /** Uses the newest saved flows that can be used, and says which ones they were. Empty when there are none. */
    // Whatever is wrong with them, guardian-server can still answer the next attempt.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    Optional<UsedBackup> use(Consumer<FlowSettings> user) {
        for (ConfigurationBackup.Copy copy : backup.load()) {
            try {
                user.accept(unpack(copy.saved()));
                return Optional.of(UsedBackup.of(copy));
            } catch (IOException | JsonException | RuntimeException exception) {
                copy.problems().report(exception);
            }
        }
        return Optional.empty();
    }

    private FlowSettings unpack(SavedConfiguration saved) throws IOException, JsonException {
        for (String version : saved.versions()) {
            versions.add(PackedJson.unpack(version));
        }
        return new SettingsReader(null, versions::has).read(saved.settings());
    }
}
