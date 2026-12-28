package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Warns about the flows that only this application does not enforce, so that nobody forgets them. */
final class MonitoredFlowsReport {

    private static final Logger LOG = LoggerFactory.getLogger(MonitoredFlowsReport.class);

    private final Set<Long> ids;
    private String reportedFlows = "";
    private Set<Long> reportedAsUnknown = Set.of();

    /**
     * Creates the report.
     *
     * @param ids the flows in the property
     */
    MonitoredFlowsReport(Set<Long> ids) {
        this.ids = ids;
    }

    void report(Configuration configuration) {
        String flows = configuration.flows().stream()
                .filter(Flow::monitoredByService)
                .map(flow -> "\"" + flow.name() + "\" (ID " + flow.id() + ")")
                .collect(Collectors.joining(", "));
        if (!flows.isEmpty() && !flows.equals(reportedFlows)) {
            LOG.warn(
                    "guardian.monitored-flows is set, so this application never blocks a request because of the flows {},"
                            + " whatever the console says. Other services still enforce them. Remove the property as soon"
                            + " as the reason for it is gone",
                    flows);
        }
        reportedFlows = flows;
        reportUnknown(configuration);
    }

    private void reportUnknown(Configuration configuration) {
        Set<Long> unknown = new TreeSet<>(ids);
        configuration.flows().forEach(flow -> unknown.remove(flow.id()));
        configuration.unreadableSettings().forEach(setting -> unknown.remove(setting.flowId()));
        if (!unknown.isEmpty() && !unknown.equals(reportedAsUnknown)) {
            List<Long> known = configuration.flows().stream().map(Flow::id).toList();
            LOG.warn(
                    "guardian.monitored-flows has IDs of flows that this application does not get: {}. They change"
                            + " nothing. The flows of this application have the IDs {}. The ID is in the log after the name of the"
                            + " flow, and in the address of its page in the console",
                    unknown,
                    known);
        }
        reportedAsUnknown = unknown;
    }
}
