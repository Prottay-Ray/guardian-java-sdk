package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import java.util.List;
import java.util.UUID;

/**
 * What the server says about all flows, without the versions themselves.
 *
 * @param delivered the same as JSON, to save it. A setting that cannot be read is replaced by the last one of its flow
 * @param flows without those that have no setting that can be read
 * @param unreadable the flows whose newest setting cannot be read
 */
record FlowSettings(
        DeliveredSettings delivered,
        Environment environment,
        List<FlowSetting> flows,
        List<UnreadableSetting> unreadable) {

    /** The versions without which new runs cannot start, and those that wait. */
    List<UUID> versionsToLoadFirst() {
        return flows.stream()
                .flatMap(flow -> flow.versionsToLoadFirst().stream())
                .toList();
    }

    /** Whether guardian-server waits for this instance, among others, before new runs use a version. */
    boolean hasWaitingVersion() {
        return flows.stream().anyMatch(flow -> flow.waitingVersion().isPresent());
    }

    /** All versions that a run can have, including the ones for new runs. */
    List<UUID> allVersions() {
        return flows.stream().flatMap(flow -> flow.versionIds().stream()).toList();
    }
}
