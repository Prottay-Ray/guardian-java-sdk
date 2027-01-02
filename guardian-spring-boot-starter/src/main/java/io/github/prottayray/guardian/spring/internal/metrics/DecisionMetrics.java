package io.github.prottayray.guardian.spring.internal.metrics;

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
import java.util.Locale;
import org.jspecify.annotations.Nullable;

public final class DecisionMetrics implements DecisionListener {

    static final String REQUESTS = "guardian.requests";
    static final String STAGES = "guardian.stages";
    private static final String RESULT = "result";
    private static final String REASON = "reason";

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

    // Under a flow that does not exist, because nobody knows which one it was.
    @Override
    public void unchecked() {
        requests.withTags(Tags.of(FlowTags.FLOW, FlowTags.UNKNOWN, FlowTags.FLOW_ID, FlowTags.UNKNOWN)
                        .and(
                                FlowTags.VERSION,
                                FlowTags.UNKNOWN,
                                "stage",
                                FlowTags.UNKNOWN,
                                RESULT,
                                "not_checked",
                                REASON,
                                "unavailable"))
                .increment();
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
                .and(FlowTags.VERSION, version == null ? FlowTags.UNKNOWN : version.toString())
                .and("stage", stage == null ? FlowTags.UNKNOWN : stage.name());
    }
}
