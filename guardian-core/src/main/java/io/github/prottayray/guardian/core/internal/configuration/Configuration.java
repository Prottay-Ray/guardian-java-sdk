package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Everything this application has to enforce, checked and compiled. It never changes: a refresh replaces it as a
 * whole.
 *
 * @param flows in the order of their IDs, in which runs are locked too. So two requests never block each other
 * @param audienceId null when this application has none
 * @param unusableVersions versions that were delivered but cannot be used
 * @param unreadableSettings flows whose newest setting cannot be read. Without an older one, they are not in the flows
 */
public record Configuration(
        String snapshotId,
        Environment environment,
        @Nullable String audienceId,
        List<Flow> flows,
        List<UnusableVersion> unusableVersions,
        List<UnreadableSetting> unreadableSettings) {

    public Optional<Flow> flow(long flowId) {
        return flows.stream().filter(flow -> flow.id() == flowId).findFirst();
    }
}
