package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Calculates how long a run can be in the cookie: the longest way through the stages with {@code CLIENT} storage.
 * Decision 27 explains why this has to be fixed when the run enters the cookie.
 */
final class CookieStay {

    private static final Duration LONGEST = Duration.ofHours(24);

    private final FlowVersion version;
    // A stage that is still being calculated has the longest time, which is right for a loop.
    private final Map<Long, Duration> longestFrom = new HashMap<>();

    private CookieStay(FlowVersion version) {
        this.version = version;
    }

    static Duration longestFrom(FlowVersion version, Stage stage) {
        return new CookieStay(version).longestFrom(stage);
    }

    private Duration longestFrom(Stage stage) {
        Stage.StoredState state = stage.state();
        if (state == null || state.storagePolicy() != StoragePolicy.CLIENT) {
            return Duration.ZERO;
        }
        Duration known = longestFrom.putIfAbsent(stage.id(), LONGEST);
        if (known != null) {
            return known;
        }
        Duration longest = Duration.ZERO;
        for (Stage next : version.successors(stage)) {
            longest = max(longest, longestFrom(next));
        }
        longest = min(longest.plus(state.timeToLive()), LONGEST);
        longestFrom.put(stage.id(), longest);
        return longest;
    }

    private static Duration max(Duration left, Duration right) {
        return left.compareTo(right) > 0 ? left : right;
    }

    private static Duration min(Duration left, Duration right) {
        return left.compareTo(right) < 0 ? left : right;
    }
}
