package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The version that new runs start with. All services of a flow change to a new version at the same time, when
 * each of them had enough time to load it.
 *
 * @param before used until the change, null for none
 * @param changesAt time of the change on the clock of this computer
 * @param after used from then on, null for none
 * @param idsBefore the versions of this service that guardian-server names for the time until the change, also when
 *     this instance cannot use them. The published one comes first
 * @param idsAfter the same from then on
 */
record VersionsForNewRuns(
        @Nullable FlowVersion before,
        Instant changesAt,
        @Nullable FlowVersion after,
        List<UUID> idsBefore,
        List<UUID> idsAfter) {

    Optional<FlowVersion> at(Instant time) {
        return Optional.ofNullable(time.isBefore(changesAt) ? before : after);
    }

    List<UUID> idsAt(Instant time) {
        return time.isBefore(changesAt) ? idsBefore : idsAfter;
    }
}
