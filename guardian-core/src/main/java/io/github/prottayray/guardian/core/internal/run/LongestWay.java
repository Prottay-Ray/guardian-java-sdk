package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Calculates how long a run can stay in one storage: the longest way through the stages that keep it there. Decision
 * 27 explains why this has to be fixed when the client gets the run.
 */
final class LongestWay {

    private static final Duration LONGEST_ON_CLIENT_SIDE = Duration.ofHours(24);

    private final FlowVersion version;
    private final StoragePolicy storage;
    private final Duration limit;
    // A stage that is still being calculated has the longest time, which is right for a loop.
    private final Map<String, Duration> longestFrom = new HashMap<>();

    private LongestWay(FlowVersion version, StoragePolicy storage, Duration limit) {
        this.version = version;
        this.storage = storage;
        this.limit = limit;
    }

    static Duration onClientSide(FlowVersion version, Stage stage) {
        return new LongestWay(version, StoragePolicy.CLIENT, LONGEST_ON_CLIENT_SIDE).from(stage);
    }

    static Duration onServerSide(FlowVersion version, Stage stage) {
        return new LongestWay(version, StoragePolicy.SERVER, Run.LONGEST).from(stage);
    }

    private Duration from(Stage stage) {
        Stage.StoredState state = stage.state();
        if (state == null || state.storagePolicy() != storage) {
            return Duration.ZERO;
        }
        Duration known = longestFrom.putIfAbsent(stage.key(), limit);
        if (known != null) {
            return known;
        }
        Duration longest = version.successors(stage).stream()
                .map(this::from)
                .max(Duration::compareTo)
                .orElse(Duration.ZERO)
                .plus(state.timeToLive());
        longest = longest.compareTo(limit) < 0 ? longest : limit;
        longestFrom.put(stage.key(), longest);
        return longest;
    }
}
