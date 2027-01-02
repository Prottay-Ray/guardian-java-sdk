package io.github.prottayray.guardian.spring.internal.metrics;

import io.micrometer.core.instrument.Tags;

final class FlowTags {

    static final String FLOW = "flow";
    static final String FLOW_ID = "flow.id";
    static final String VERSION = "version";
    static final String UNKNOWN = "unknown";

    private FlowTags() {}

    // Two flows can have the same name, and a name can change.
    static Tags of(long id, String name) {
        return Tags.of(FLOW, name, FLOW_ID, Long.toString(id));
    }
}
