package io.github.prottayray.guardian.core.internal.redis;

import java.util.List;

// The prefix has the environment and the audience, which can share a Redis with others.
record RunKeys(long flowId, String runId, String prefix) {

    // In the order that all scripts expect.
    List<String> all() {
        return List.of(prefix + ":lock:" + runId, prefix + ":run:" + runId, prefix + ":visit:" + runId);
    }
}
