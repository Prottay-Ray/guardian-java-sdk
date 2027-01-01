package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/*
 * publishedVersionId: what new runs use now. Null while the first version of the flow waits: then the flow does not
 *     run, and nothing is checked
 * nextVersionId: the version that waits until all connected instances have it. No run starts with it
 * previousVersionId: what new runs use when this instance cannot use the published version
 * versionIds: the versions that a run can have and that have a stage in this service. The other three are missing here
 *     when they have none
 */
record FlowSetting(
        long flowId,
        long projectId,
        String flowName,
        boolean enabled,
        EnforcementMode enforcementMode,
        @Nullable UUID publishedVersionId,
        @Nullable UUID nextVersionId,
        @Nullable UUID previousVersionId,
        List<UUID> versionIds) {

    private static final String PUBLISHED = "publishedVersionId";

    static FlowSetting read(JsonObject flow) throws JsonException {
        // Null means that the flow does not run. When the field is missing, nobody knows whether it does.
        if (!flow.values().containsKey(PUBLISHED)) {
            throw new JsonException(PUBLISHED + " is missing");
        }
        return new FlowSetting(
                flow.required("id", JsonType.NUMBER),
                flow.required("projectId", JsonType.NUMBER),
                flow.required("name", JsonType.TEXT),
                flow.required("enabled", JsonType.FLAG),
                flow.required("enforcementMode", JsonType.constantOf(EnforcementMode.class)),
                flow.optional(PUBLISHED, JsonType.ID).orElse(null),
                flow.optional("nextVersionId", JsonType.ID).orElse(null),
                flow.optional("previousVersionId", JsonType.ID).orElse(null),
                flow.required("versionIds", JsonType.listOf(JsonType.ID)));
    }

    // Nothing gets stricter: any other mode stays.
    FlowSetting monitored() {
        return enforcementMode == EnforcementMode.ENFORCE
                ? new FlowSetting(
                        flowId,
                        projectId,
                        flowName,
                        enabled,
                        EnforcementMode.MONITOR,
                        publishedVersionId,
                        nextVersionId,
                        previousVersionId,
                        versionIds)
                : this;
    }

    // Empty when it has no stage in this service.
    Optional<UUID> waitingVersion() {
        return delivered(nextVersionId).findFirst();
    }

    // The published version and the one instead of it. Empty when new runs do not need this service.
    List<UUID> versionsForNewRuns() {
        return delivered(publishedVersionId).findAny().isEmpty()
                ? List.of()
                : Stream.concat(delivered(publishedVersionId), delivered(previousVersionId))
                        .distinct()
                        .toList();
    }

    List<UUID> versionsToLoadFirst() {
        return Stream.concat(waitingVersion().stream(), versionsForNewRuns().stream())
                .distinct()
                .toList();
    }

    // The server leaves out a version that has no stage in this service.
    private Stream<UUID> delivered(@Nullable UUID id) {
        return id == null || !versionIds.contains(id) ? Stream.empty() : Stream.of(id);
    }
}
