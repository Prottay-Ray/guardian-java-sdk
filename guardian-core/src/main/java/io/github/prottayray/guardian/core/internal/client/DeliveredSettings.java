package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.json.JsonObject;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/*
 * The versions themselves never change and come separately.
 *
 * flows: with the IDs of the versions that runs can have
 * clockDifference: what to add to a time of the server to get the time of this computer
 */
public record DeliveredSettings(
        String snapshotId,
        JsonObject environment,
        @Nullable String audienceId,
        List<JsonObject> flows,
        Duration clockDifference) {}
