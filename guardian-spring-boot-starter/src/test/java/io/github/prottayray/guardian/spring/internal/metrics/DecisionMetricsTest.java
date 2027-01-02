package io.github.prottayray.guardian.spring.internal.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DecisionMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DecisionMetrics metrics = new DecisionMetrics(registry);

    @Test
    void whenConfigurationChanges_thenUncheckedRequestsStayCounted() {
        new DecisionMetrics(registry).unchecked();

        OldSeries.keepOnly(configuration(), registry);

        assertThat(registry.get("guardian.requests")
                        .tag("flow.id", "unknown")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void whenVersionIsGone_thenOnlyItsSeriesGo() {
        count(flow("Booking", 1, 2), 1);
        count(flow("Booking", 1, 2), 2);

        OldSeries.keepOnly(configuration(flow("Booking", 2, 3)), registry);

        assertThat(versions()).containsExactly("2");
    }

    @Test
    void whenVersionCannotBeUsedAnyMore_thenItsSeriesStay() {
        count(flow("Booking", 1), 1);

        Flow unusable = flow("Booking", Set.of(id(1)), Map.of(), Map.of(id(1), 1L));
        OldSeries.keepOnly(configuration(unusable), registry);

        assertThat(versions()).containsExactly("1");
    }

    // After a start, the numbers of older versions are not known at first.
    @Test
    void whenOlderVersionsAreStillLoading_thenNothingOfTheFlowGoes() {
        count(flow("Booking", 1, 2), 1);

        Flow loading = flow("Booking", Set.of(id(1), id(2)), Map.of(id(2), version(2)), Map.of());
        OldSeries.keepOnly(configuration(loading), registry);

        assertThat(versions()).containsExactly("1");
    }

    @Test
    void whenFlowIsRenamedOrGone_thenItsSeriesGo() {
        count(flow("Booking", 1), 1);
        metrics.refused(FlowResult.unavailable(flow("Booking", 1), "Redis is down"));
        OldSeries.keepOnly(configuration(flow("Booking", 1)), registry);
        assertThat(versions()).containsExactlyInAnyOrder("1", "unknown");

        OldSeries.keepOnly(configuration(flow("Trip", 1)), registry);
        assertThat(versions()).isEmpty();

        count(flow("Trip", 1), 1);
        OldSeries.keepOnly(configuration(), registry);
        assertThat(versions()).isEmpty();
    }

    // An application can do this when it has too many series.
    @Test
    void whenApplicationTakesTheVersionAway_thenAllVersionsShareCounterThatStays() {
        registry.config().meterFilter(MeterFilter.ignoreTags("version"));
        count(flow("Booking", 1, 2), 1);
        count(flow("Booking", 1, 2), 2);

        OldSeries.keepOnly(configuration(flow("Booking", 2)), registry);

        assertThat(registry.find("guardian.stages").counters())
                .singleElement()
                .extracting(Counter::count)
                .isEqualTo(2.0);
    }

    private void count(Flow flow, int version) {
        Stage stage = new Stage("pay", true, "Pay", null, null, null, false);
        metrics.handled(flow, StageExecution.first(version(version), stage, null), null);
    }

    private List<String> versions() {
        return registry.getMeters().stream()
                .map(meter -> meter.getId().getTag("version"))
                .toList();
    }

    private static Configuration configuration(Flow... flows) {
        return new Configuration("snapshot", null, null, List.of(flows), List.of(), List.of());
    }

    private static Flow flow(String name, Integer... versions) {
        Map<UUID, FlowVersion> usable = Arrays.stream(versions)
                .map(DecisionMetricsTest::version)
                .collect(Collectors.toMap(FlowVersion::id, Function.identity()));
        return flow(name, usable.keySet(), usable, Map.of());
    }

    private static Flow flow(
            String name, Set<UUID> delivered, Map<UUID, FlowVersion> usable, Map<UUID, Long> unusable) {
        return new Flow(
                7,
                1,
                name,
                true,
                EnforcementMode.ENFORCE,
                false,
                List.copyOf(delivered),
                usable,
                unusable,
                null,
                List.of(),
                List.of());
    }

    private static FlowVersion version(int number) {
        return new FlowVersion(id(number), number, true, false, List.of(), List.of());
    }

    private static UUID id(int number) {
        return new UUID(0, number);
    }
}
