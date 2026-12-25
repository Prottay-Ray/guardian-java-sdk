package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;

/** One version of a flow, with all of its stages, also those of other services. It never changes. */
public record FlowVersion(
        long id, long number, boolean contextPropagationEnabled, List<Stage> stages, List<Connector> connectors) {}
