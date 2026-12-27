package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.spring.internal.RefusalReasons;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Counts what flows say about requests. */
public final class DecisionMetrics implements DecisionListener {

    private static final String RESULT = "result";
    private static final String REASON = "reason";

    private final Meter.MeterProvider<Counter> requests;
    private final Meter.MeterProvider<Counter> stages;

    public DecisionMetrics(MeterRegistry registry) {
        requests = Counter.builder("guardian.requests")
                .description("Requests that belong to a flow, and what it says about them")
                .withRegistry(registry);
        stages = Counter.builder("guardian.stages")
                .description("Stages that the application handled")
                .withRegistry(registry);
    }

    @Override
    public void allowed(FlowResult result) {
        boolean isChecked = result.flow().enforcementMode() != EnforcementMode.CONTEXT_ONLY;
        requests.withTags(tags(result.flow(), result.stage())
                        .and(RESULT, isChecked ? "allowed" : "not_checked", REASON, "none"))
                .increment();
    }

    @Override
    public void refused(FlowResult result) {
        String reason = RefusalReasons.of(result).name().toLowerCase(Locale.ROOT);
        requests.withTags(tags(result.flow(), result.stage())
                        .and(RESULT, result.isEnforced() ? "blocked" : "would_block", REASON, reason))
                .increment();
    }

    @Override
    public void handled(Flow flow, Stage stage, @Nullable Rule failed) {
        count(flow, stage, failed == null ? "done" : "not_done");
    }

    @Override
    public void unsaved(Flow flow, Stage stage) {
        count(flow, stage, "not_saved");
    }

    private void count(Flow flow, Stage stage, String result) {
        stages.withTags(tags(flow, stage).and(RESULT, result)).increment();
    }

    private static Tags tags(Flow flow, @Nullable NamedStage stage) {
        return FlowTags.of(flow.id(), flow.name()).and("stage", stage == null ? "unknown" : stage.name());
    }
}
