package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A complete configuration as the server delivered it, with the flow versions of all pages.
 *
 * @param clockDifference what to add to a time of the server to get the time of this computer
 */
public record ConfigurationDocument(
        String snapshotId,
        JsonObject environment,
        @Nullable String audienceId,
        List<JsonObject> flowVersions,
        Duration clockDifference) {}
