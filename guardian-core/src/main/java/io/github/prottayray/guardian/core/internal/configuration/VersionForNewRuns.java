package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What new runs start with in this instance.
 *
 * @param version null when no run starts, or when this instance can use no version that it could take
 * @param uncheckable the stages of the version that new runs should have, when this instance can use neither it nor an
 *     older one
 */
record VersionForNewRuns(@Nullable FlowVersion version, List<UncheckableStage> uncheckable) {

    static final VersionForNewRuns NONE = new VersionForNewRuns(null, List.of());
}
