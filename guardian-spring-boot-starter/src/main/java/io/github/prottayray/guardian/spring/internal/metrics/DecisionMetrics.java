package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.spring.internal.RefusalReasons;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Counts what flows say about requests, for each version of a flow. */
public final class DecisionMetrics implements DecisionListener {

    private static final String REQUESTS = "guardian.requests";
    private static final String STAGES = "guardian.stages";
    private static final String RESULT = "result";
    private static final String REASON = "reason";
    private static final String UNKNOWN = "unknown";

    private final Meter.MeterProvider<Counter> requests;
    private final Meter.MeterProvider<Counter> stages;

    public DecisionMetrics(MeterRegistry registry) {
        requests = Counter.builder(REQUESTS)
                .description("Requests that belong to a flow, and what it says about them")
                .withRegistry(registry);
        stages = Counter.builder(STAGES)
                .description("Stages that the application handled")
                .withRegistry(registry);
    }

    @Override
    public void allowed(FlowResult result) {
        boolean isChecked = result.flow().enforcementMode() != EnforcementMode.CONTEXT_ONLY;
        count(result, isChecked ? "allowed" : "not_checked", "none");
    }

    @Override
    public void refused(FlowResult result) {
        String reason = RefusalReasons.of(result).name().toLowerCase(Locale.ROOT);
        count(result, result.isEnforced() ? "blocked" : "would_block", reason);
    }

    @Override
    public void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {
        count(flow, execution, failed == null ? "done" : "not_done");
    }

    @Override
    public void unsaved(Flow flow, StageExecution execution) {
        count(flow, execution, "not_saved");
    }

    private void count(FlowResult result, String says, String reason) {
        requests.withTags(tags(result.flow(), result.versionNumber(), result.stage())
                        .and(RESULT, says, REASON, reason))
                .increment();
    }

    private void count(Flow flow, StageExecution execution, String result) {
        stages.withTags(tags(flow, execution.version().number(), execution.stage())
                        .and(RESULT, result))
                .increment();
    }

    private static Tags tags(Flow flow, @Nullable Long version, @Nullable NamedStage stage) {
        return FlowTags.of(flow.id(), flow.name())
                .and(FlowTags.VERSION, version == null ? UNKNOWN : version.toString())
                .and("stage", stage == null ? UNKNOWN : stage.name());
    }

    /**
     * Forgets what it counted for flows and versions that are gone. Otherwise every publication would leave series
     * behind until the application ends. A request that began before can bring one back, until the next change.
     */
    static void keepOnly(Configuration configuration, MeterRegistry registry) {
        for (String name : List.of(REQUESTS, STAGES)) {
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
                && configuration.flows().stream()
                        .filter(flow -> Long.toString(flow.id()).equals(flowId))
                        .noneMatch(flow -> flow.name().equals(flowName) && canHave(flow, version));
    }

    private static boolean canHave(Flow flow, String version) {
        // While older versions are being loaded, nobody knows their numbers.
        boolean isLoading = flow.versions().size() + flow.unusableVersions().size()
                < flow.deliveredVersionIds().size();
        return isLoading
                || UNKNOWN.equals(version)
                || flow.versions().values().stream()
                        .anyMatch(known -> Long.toString(known.number()).equals(version))
                || flow.unusableVersions().values().stream()
                        .anyMatch(number -> number.toString().equals(version));
    }
}
