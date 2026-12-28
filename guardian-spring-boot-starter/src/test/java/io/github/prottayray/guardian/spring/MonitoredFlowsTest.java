package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.SampleFlow;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Somebody whose service is blocked by a flow of another team lets the requests pass with a property. */
@ExtendWith(OutputCaptureExtension.class)
class MonitoredFlowsTest {

    private static final List<SampleFlow> FLOWS = List.of(
            flow(1).stage("bookings").stage("payments").build(),
            flow(2).stage("monitored-bookings").stage("status").build(),
            flow(3).mode("CONTEXT_ONLY").stage("context-only-bookings").build());

    @Test
    void whenFlowIsMonitoredHere_thenItReportsAndBlocksNothing(CapturedOutput output) {
        try (TestApplication application =
                TestApplication.start(FLOWS, Monitoring.with("guardian.monitored-flows=1,3,99"))) {
            Monitoring monitoring = new Monitoring(application);
            Browser user = application.newBrowser();

            assertThat(user.post("/payments").statusCode()).isEqualTo(200);
            assertThat(user.post("/status").statusCode())
                    .as("a flow that is not in the property")
                    .isEqualTo(409);

            assertThat(monitoring.metric(
                            "guardian_requests_total", "flow_id=\"1\"", "result=\"would_block\"", "reason=\"no_run\""))
                    .isEqualTo(1);
            assertThat(monitoring.get("health/guardian").body())
                    .contains(
                            "\"status\":\"UP\"",
                            "\"monitoredFlows\":[\"flow \\\"Flow 1\\\" (ID 1)\",\"flow \\\"Flow 3\\\" (ID 3)\"]");
            assertThat(output.getOut())
                    .containsOnlyOnce(
                            "never blocks a request because of the flows \"Flow 1\" (ID 1), \"Flow 3\" (ID 3),")
                    .containsOnlyOnce("this application does not get: [99]. They change nothing");
        }
    }

    @Test
    void whenPropertyIsNotSet_thenNothingIsSaidAboutIt(CapturedOutput output) {
        try (TestApplication application = TestApplication.start(FLOWS, Monitoring.PROPERTIES)) {
            assertThat(application.newBrowser().post("/payments").statusCode()).isEqualTo(409);
            assertThat(new Monitoring(application).get("health/guardian").body())
                    .doesNotContain("monitoredFlows");
            assertThat(output.getOut()).doesNotContain("guardian.monitored-flows");
        }
    }
}
