package io.github.prottayray.guardian.core.internal.configuration;

import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * What guardian-server says about new runs. Each version can be one without a stage in this service.
 *
 * @param publishedId what new runs use now. Null while the first version of the flow waits
 * @param waitingId the version that waits until all connected instances have it, or null
 * @param previousId what new runs use when this instance cannot use the published one, or null
 * @param current what new runs of this instance use
 */
record VersionsForNewRuns(
        @Nullable UUID publishedId,
        @Nullable UUID waitingId,
        @Nullable UUID previousId,
        VersionForNewRuns current) {

    /** The version that waits comes first, because somebody waits for what this instance says about it. */
    Stream<UUID> ids() {
        return Stream.concat(
                Stream.ofNullable(waitingId),
                Stream.concat(Stream.ofNullable(publishedId), Stream.ofNullable(previousId)));
    }
}
