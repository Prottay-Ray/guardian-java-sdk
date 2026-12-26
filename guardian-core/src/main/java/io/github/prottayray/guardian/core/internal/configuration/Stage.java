package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One request within a flow.
 *
 * @param key names the stage in its version, and stays the same in the next versions of the flow
 * @param ownedByThisService whether requests of this application can be this stage
 * @param state what is kept after this stage, null for a last stage
 * @param storesEnd whether the store remembers that the run ended here, so that only one request can end it. Only a last
 *     stage can have it
 */
public record Stage(
        String key,
        boolean ownedByThisService,
        String name,
        StageIdentifier identifier,
        StageValidator validator,
        @Nullable StoredState state,
        boolean storesEnd)
        implements NamedStage {

    /** Which requests are this stage. Only a stage of this service has it. */
    public Expression requestMatcher() {
        return Objects.requireNonNull(identifier.requestMatcher());
    }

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
