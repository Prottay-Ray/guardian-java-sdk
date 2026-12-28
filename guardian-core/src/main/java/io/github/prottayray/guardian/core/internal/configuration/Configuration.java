package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/*
 * It never changes: a refresh replaces it as a whole.
 *
 * flows: in the order of their IDs, in which runs are locked too. So two requests never block each other
 * unreadableSettings: flows whose newest setting cannot be read. Without an older one, they are not in the flows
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
