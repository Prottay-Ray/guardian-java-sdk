package io.github.prottayray.guardian.spring.internal.metrics;

import io.micrometer.core.instrument.Tags;

/** How metrics name a flow. */
final class FlowTags {

    private FlowTags() {}

    // Two flows can have the same name, and a name can change.
    static Tags of(long id, String name) {
        return Tags.of("flow", name, "flow.id", Long.toString(id));
    }
}
