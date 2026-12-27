package io.github.prottayray.guardian.core.internal.state;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Real configurations lead to exactly the reports in the examples of the contract. The whole JSON is compared, so a field
 * that is null or false is not the same as a missing one.
 */
class ReportedExamplesTest {

    private static final String FIRST = "a0000000-0000-4000-8000-000000000002";
    private static final String SECOND = "a0000000-0000-4000-8000-000000000003";

    private TestConfiguration configuration = new TestConfiguration();

    @Test
    void whenNothingIsWrong_thenReportIsAsInTheExample() throws Exception {
        configuration.publish(flow(1).version(10, 10).stage("book").build());

        assertThat(reportWith(Map.of(10, FIRST))).isEqualTo(example("A healthy instance"));
    }

    @Test
    void whenThereAreNoFlows_thenReportIsAsInTheExample() throws Exception {
        assertThat(reportWith(Map.of())).isEqualTo(example("No flows."));
    }

    @Test
    void whenServiceOnlyMonitorsFlow_thenReportIsAsInTheExample() throws Exception {
        configuration = new TestConfiguration(Set.of(1L));
        configuration.publish(flow(1).version(10, 10).stage("book").build());

        assertThat(reportWith(Map.of(10, FIRST))).isEqualTo(example("The service only monitors"));
    }

    @Test
    void whenTwoVersionsCannotBeUsed_thenReportIsAsInTheExample() throws Exception {
        SampleFlow unknownRule = flow(1).version(12, 12).stage("book").build().with("requires", "[\"NEW\"]");
        SampleFlow older = flow(1).version(11, 12).stage("book").build();
        configuration.publishWithProblems(unknownRule, older);
        configuration.publishWithoutVersions(
                unknownRule, older, flow(2).version(20, 20).stage("pay").build());

        // The example leaves out the older version, which has no problem.
        Map<?, ?> report = (Map<?, ?>) reportWith(Map.of(12, FIRST, 20, SECOND));
        List<?> versions = (List<?>) report.get("versions");
        assertThat(versions).hasSize(3);
        assertThat(versions.subList(0, 2)).isEqualTo(((Map<?, ?>) example("Two versions")).get("versions"));
    }

    @Test
    void whenSettingCannotBeReadAndThereIsNoEarlierOne_thenReportIsAsInTheExample() throws Exception {
        configuration.publishWithProblems(
                flow(1).version(20, 20).mode("STRICT").stage("pay").build());

        assertThat(reportWith(Map.of(20, SECOND))).isEqualTo(example("The instance cannot read"));
    }

    /** Sends a report, with the IDs of the example instead of those of the test. */
    private Object reportWith(Map<Integer, String> ids) throws Exception {
        List<String> sent = new ArrayList<>();
        new InstanceReporter(sent::add, "REDIS", Optional::empty, Clock.systemUTC())
                .report(configuration.current().orElseThrow());
        assertThat(sent).hasSize(1);
        String json = sent.get(0);
        for (Map.Entry<Integer, String> id : ids.entrySet()) {
            json = json.replace(SampleFlow.id(id.getKey()).toString(), id.getValue());
        }
        return JsonReader.read(json.getBytes(StandardCharsets.UTF_8));
    }

    private static Object example(String name) throws Exception {
        try (InputStream file = ReportedExamplesTest.class.getResourceAsStream("/delivery-examples.json")) {
            List<?> all = (List<?>) ((Map<?, ?>) JsonReader.read(file.readAllBytes())).get("instanceStates");
            List<?> found = all.stream()
                    .map(Map.class::cast)
                    .filter(example -> ((String) example.get("case")).startsWith(name))
                    .map(example -> example.get("request"))
                    .toList();
            assertThat(found).as(name).hasSize(1);
            return found.get(0);
        }
    }
}
