package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a flow does for this application.
 *
 * @param effectiveAt from when new runs use the published version, on the clock of this computer
 * @param previousVersionId what new runs use until then, null for none
 * @param versionIds the versions that a run can have and that have a stage in this service. The published and the
 *     previous one are missing here when they have none
 */
record FlowSetting(
        long flowId,
        long projectId,
        String flowName,
        boolean enabled,
        EnforcementMode enforcementMode,
        UUID publishedVersionId,
        Instant effectiveAt,
        @Nullable UUID previousVersionId,
        List<UUID> versionIds) {

    static FlowSetting read(JsonObject flow, Duration clockDifference) throws JsonException {
        return new FlowSetting(
                flow.required("id", JsonType.NUMBER),
                flow.required("projectId", JsonType.NUMBER),
                flow.required("name", JsonType.TEXT),
                flow.required("enabled", JsonType.FLAG),
                flow.required("enforcementMode", JsonType.constantOf(EnforcementMode.class)),
                flow.required("publishedVersionId", JsonType.ID),
                flow.required("effectiveAt", JsonType.TIME).plus(clockDifference),
                flow.optional("previousVersionId", JsonType.ID).orElse(null),
                flow.required("versionIds", JsonType.listOf(JsonType.ID)));
    }

    /** The same setting, but this application does not enforce it. Nothing gets stricter: any other mode stays. */
    FlowSetting monitored() {
        return enforcementMode == EnforcementMode.ENFORCE
                ? new FlowSetting(
                        flowId,
                        projectId,
                        flowName,
                        enabled,
                        EnforcementMode.MONITOR,
                        publishedVersionId,
                        effectiveAt,
                        previousVersionId,
                        versionIds)
                : this;
    }

    /** The previous version, which also goes on when the published one cannot be used. Without one, the published one. */
    Optional<UUID> firstVersionForNewRuns() {
        return versionIds.stream()
                .filter(id -> id.equals(previousVersionId))
                .findFirst()
                .or(() -> versionsForNewRuns().stream().findFirst());
    }

    List<UUID> versionsForNewRuns() {
        return versionIds.stream()
                .filter(id -> id.equals(publishedVersionId) || id.equals(previousVersionId))
                .toList();
    }
}
