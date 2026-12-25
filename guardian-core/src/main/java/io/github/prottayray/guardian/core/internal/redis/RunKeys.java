package io.github.prottayray.guardian.core.internal.redis;

import java.util.List;

/**
 * Names one run in Redis.
 *
 * @param prefix the environment and the audience, which can share a Redis with others
 */
record RunKeys(long flowId, String runId, String prefix) {

    /** The keys as all scripts expect them. */
    List<String> all() {
        return List.of(prefix + ":lock:" + runId, prefix + ":run:" + runId, prefix + ":visit:" + runId);
    }
}
