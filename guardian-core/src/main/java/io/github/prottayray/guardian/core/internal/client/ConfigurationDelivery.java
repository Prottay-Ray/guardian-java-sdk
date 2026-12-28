package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface ConfigurationDelivery {

    String serviceName();

    /*
     * completeSnapshotId: the settings that this instance uses with all of their versions, or null. The server shows
     *     people which instances have a version, so an instance that still misses one must not send it
     *
     * Returns nothing when nothing changed since then.
     */
    Optional<DeliveredSettings> loadSettings(@Nullable String completeSnapshotId) throws ConfigurationLoadException;

    /*
     * Takes at most MAX_VERSIONS IDs. A version that is no longer in the settings is left out, because somebody can
     * publish at any moment.
     */
    List<JsonObject> loadVersions(List<UUID> ids) throws ConfigurationLoadException;

    // Lets go of connections and threads. The next load gets new ones.
    default void disconnect() {}
}
