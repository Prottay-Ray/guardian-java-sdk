package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.saved.SavedConfiguration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

final class SavedFlows {

    private final ConfigurationBackup backup;
    private final LoadedVersions versions;

    SavedFlows(ConfigurationBackup backup, LoadedVersions versions) {
        this.backup = backup;
        this.versions = versions;
    }

    /*
     * The newest that can be used. Empty when there are none. Whatever is wrong with them, guardian-server can still
     * answer the next attempt.
     */
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    Optional<UsedBackup> use(Consumer<FlowSettings> user) {
        for (ConfigurationBackup.Copy copy : backup.load()) {
            try {
                user.accept(unpack(copy.saved()));
                return Optional.of(UsedBackup.of(copy));
            } catch (IOException | JsonException | RuntimeException | LinkageError | StackOverflowError exception) {
                copy.problems().report(exception);
            }
        }
        return Optional.empty();
    }

    // A flow that cannot be read goes on with its last setting.
    FlowSettings read(DeliveredSettings delivered, @Nullable FlowSettings last) throws JsonException {
        FlowSettings loaded = new SettingsReader(last, versions::has).read(delivered);
        if (last != null || loaded.unreadable().isEmpty()) {
            return loaded;
        }
        // This application has just started, but the time before may have saved a setting that can be read.
        List<FlowSettings> before = new ArrayList<>(1);
        use(before::add);
        return new SettingsReader(before.isEmpty() ? null : before.get(0), versions::has).read(delivered);
    }

    private FlowSettings unpack(SavedConfiguration saved) throws IOException, JsonException {
        for (String version : saved.versions()) {
            versions.add(PackedJson.unpack(version));
        }
        return new SettingsReader(null, versions::has).read(saved.settings());
    }
}
