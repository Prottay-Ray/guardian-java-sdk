package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import java.util.List;
import java.util.UUID;

/*
 * delivered: the same as JSON, to save it. A setting that cannot be read is replaced by the last one of its flow
 * flows: without those that have no setting that can be read
 */
record FlowSettings(
        DeliveredSettings delivered,
        Environment environment,
        List<FlowSetting> flows,
        List<UnreadableSetting> unreadable) {

    List<UUID> versionsToLoadFirst() {
        return flows.stream()
                .flatMap(flow -> flow.versionsToLoadFirst().stream())
                .toList();
    }

    // Whether guardian-server waits for this instance, among others, before new runs use a version.
    boolean hasWaitingVersion() {
        return flows.stream().anyMatch(flow -> flow.waitingVersion().isPresent());
    }

    List<UUID> allVersions() {
        return flows.stream().flatMap(flow -> flow.versionIds().stream()).toList();
    }
}
