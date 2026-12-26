package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What new runs start with for some time.
 *
 * @param version null when no run starts, or when this instance can use no version that it could take
 * @param uncheckable the stages of the version that new runs should have, when this instance can use neither it nor an
 *     older one
 * @param ids the versions of this service that guardian-server names for this time, also when this instance cannot use
 *     them. The published one comes first
 */
record VersionForNewRuns(@Nullable FlowVersion version, List<UncheckableStage> uncheckable, List<UUID> ids) {}
