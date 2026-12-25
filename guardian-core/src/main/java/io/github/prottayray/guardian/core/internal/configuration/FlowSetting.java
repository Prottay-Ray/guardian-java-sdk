package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a flow does for this application.
 *
 * @param effectiveAt from when new runs use the published version, on the clock of this computer
 * @param previousVersionId what new runs use until then, null for none
 */
record FlowSetting(
        long flowId,
        String flowName,
        boolean enabled,
        EnforcementMode enforcementMode,
        long publishedVersionId,
        Instant effectiveAt,
        @Nullable Long previousVersionId) {

    static FlowSetting read(JsonObject flow, Duration clockDifference) throws JsonException {
        return new FlowSetting(
                flow.required("id", JsonType.NUMBER),
                flow.required("name", JsonType.TEXT),
                flow.required("enabled", JsonType.FLAG),
                flow.required("enforcementMode", JsonType.constantOf(EnforcementMode.class)),
                flow.required("publishedVersionId", JsonType.NUMBER),
                flow.optional("effectiveAt", JsonType.TIME)
                        .map(time -> time.plus(clockDifference))
                        .orElse(Instant.MIN),
                flow.optional("previousVersionId", JsonType.NUMBER).orElse(null));
    }
}
