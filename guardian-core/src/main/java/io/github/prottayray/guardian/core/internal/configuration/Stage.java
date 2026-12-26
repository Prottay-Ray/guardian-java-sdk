package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One request within a flow.
 *
 * @param ownedByThisService whether requests of this application can be this stage
 * @param state what is kept after this stage, null for a last stage
 */
public record Stage(
        long id,
        String key,
        boolean ownedByThisService,
        String name,
        StageIdentifier identifier,
        StageValidator validator,
        @Nullable StoredState state) {

    /** Whether a request without a run can start one here. */
    public boolean startsRun() {
        return identifier.resolutionPolicy() == ResolutionPolicy.INITIALIZE;
    }

    /** Whether what the client sent can say which run a request belongs to. */
    public boolean findsRunFromClient() {
        return identifier.resolutionPolicy() == ResolutionPolicy.COOKIE_ONLY
                || identifier.resolutionPolicy() == ResolutionPolicy.COOKIE_OR_IDENTIFIER;
    }

    /** Whether values in the request say which run it belongs to. */
    public boolean findsRunByLookup(boolean isNothingSent) {
        return identifier.resolutionPolicy() == ResolutionPolicy.IDENTIFIER_ONLY
                || isNothingSent && identifier.resolutionPolicy() == ResolutionPolicy.COOKIE_OR_IDENTIFIER;
    }

    /** Whether the run is there after this stage. */
    public boolean isStoredIn(StoragePolicy storage) {
        return state != null && state.storagePolicy() == storage;
    }

    /**
     * What is kept between this stage and the next one.
     *
     * @param timeToLive how long the next stage can take
     * @param contextWhitelist names of the values to keep, null for all
     */
    public record StoredState(
            StoragePolicy storagePolicy,
            Duration timeToLive,
            @Nullable Set<String> contextWhitelist) {}
}
