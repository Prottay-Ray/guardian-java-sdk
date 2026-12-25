package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One request within a flow.
 *
 * @param state what is kept after this stage, null for a last stage
 */
public record Stage(
        long id,
        String key,
        long serviceId,
        String name,
        StageIdentifier identifier,
        StageValidator validator,
        @Nullable StoredState state) {

    /**
     * What is kept between this stage and the next one.
     *
     * @param timeToLive how long the next stage can take
     * @param contextWhitelist names of the values to keep, null for all
     */
    public record StoredState(
            ContextStoragePolicy storagePolicy,
            Duration timeToLive,
            @Nullable Set<String> contextWhitelist) {}
}
