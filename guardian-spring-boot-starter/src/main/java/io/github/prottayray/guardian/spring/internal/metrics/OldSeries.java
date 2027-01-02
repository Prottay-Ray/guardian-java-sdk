package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;

final class OldSeries {

    private OldSeries() {}

    /*
     * Forgets what was counted for flows and versions that are gone. Otherwise every publication would leave series
     * behind until the application ends. A request that began before can bring one back, until the next change.
     */
    static void keepOnly(Configuration configuration, MeterRegistry registry) {
        for (String name : List.of(DecisionMetrics.REQUESTS, DecisionMetrics.STAGES)) {
            registry.find(name).counters().stream()
                    .filter(counter -> isGone(counter.getId(), configuration))
                    .forEach(registry::remove);
        }
    }

    // A filter of the application can take labels away. Then the counter belongs to more than one version, and stays.
    private static boolean isGone(Meter.Id counter, Configuration configuration) {
        String flowId = counter.getTag(FlowTags.FLOW_ID);
        String flowName = counter.getTag(FlowTags.FLOW);
        String version = counter.getTag(FlowTags.VERSION);
        return flowId != null
                && flowName != null
                && version != null
                && !FlowTags.UNKNOWN.equals(flowId)
                && configuration.flows().stream()
                        .filter(flow -> Long.toString(flow.id()).equals(flowId))
                        .noneMatch(flow -> flow.name().equals(flowName) && canHave(flow, version));
    }

    private static boolean canHave(Flow flow, String version) {
        // While older versions are being loaded, nobody knows their numbers.
        boolean isLoading = flow.versions().size() + flow.unusableVersions().size()
                < flow.deliveredVersionIds().size();
        return isLoading
                || FlowTags.UNKNOWN.equals(version)
                || flow.versions().values().stream()
                        .anyMatch(known -> Long.toString(known.number()).equals(version))
                || flow.unusableVersions().values().stream()
                        .anyMatch(number -> number.toString().equals(version));
    }
}
