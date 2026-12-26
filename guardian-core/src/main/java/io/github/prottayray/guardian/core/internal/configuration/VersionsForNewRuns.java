package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;

/**
 * The version that new runs start with. All services of a flow change to a new version at the same time, when
 * each of them had enough time to load it.
 *
 * @param before used until the change
 * @param changesAt time of the change on the clock of this computer
 * @param after used from then on
 */
record VersionsForNewRuns(VersionForNewRuns before, Instant changesAt, VersionForNewRuns after) {

    VersionForNewRuns at(Instant time) {
        return time.isBefore(changesAt) ? before : after;
    }
}
