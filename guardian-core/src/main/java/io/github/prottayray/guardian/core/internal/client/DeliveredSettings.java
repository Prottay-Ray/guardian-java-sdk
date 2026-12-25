package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What the flows do now, as the server delivered it. The versions themselves never change and come separately.
 *
 * @param flows the setting of each flow, with the IDs of the versions that runs can have
 * @param clockDifference what to add to a time of the server to get the time of this computer
 */
public record DeliveredSettings(
        String snapshotId,
        JsonObject environment,
        @Nullable String audienceId,
        List<JsonObject> flows,
        Duration clockDifference) {}
