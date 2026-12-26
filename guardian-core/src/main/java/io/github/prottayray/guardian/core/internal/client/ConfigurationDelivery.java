package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Delivers the settings of all flows and single flow versions, in the form of the contract with guardian-server. */
public interface ConfigurationDelivery {

    /** The service that this application is. */
    String serviceName();

    /**
     * Loads what all flows do now.
     *
     * @param completeSnapshotId the settings that this instance uses with all of their versions, or null. The server
     *     shows people which instances have a version, so an instance that still misses one must not send it
     * @return empty when nothing changed since then
     */
    Optional<DeliveredSettings> loadSettings(@Nullable String completeSnapshotId) throws ConfigurationLoadException;

    /**
     * Loads versions, in any order. One that is no longer in the settings is left out, because somebody can publish
     * at any moment.
     *
     * @param ids at most {@link ConfigurationClient#MAX_VERSIONS}
     */
    List<JsonObject> loadVersions(List<UUID> ids) throws ConfigurationLoadException;

    /** Lets go of connections and threads. The next load gets new ones. */
    default void disconnect() {}
}
