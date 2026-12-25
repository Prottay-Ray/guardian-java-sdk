package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** An application hears about refused requests, and nothing that it does with them harms a request. */
@ExtendWith(OutputCaptureExtension.class)
class FlowRefusalTest {

    private static final int MORE_THAN_CAN_WAIT = 1_100;
    private static final List<SampleFlow> FLOWS = List.of(
            flow(1).stage("bookings").stage("payments").build(),
            flow(2).mode("MONITOR")
                    .stage("monitored-bookings")
                    .stage("monitored-payments")
                    .build());

    private final BlockingQueue<FlowRefusal> heard = Listeners.HEARD;

    @BeforeEach
    void forgetEverything() {
        heard.clear();
    }

    @Test
    void whenRequestIsRefused_thenAllListenersHearItInAnotherThread() throws InterruptedException {
        try (TestApplication application = TestApplication.start(FLOWS, Listeners.class)) {
            Instant begin = Instant.now();
            application.newBrowser().post("/bookings");
            application.newBrowser().post("/payments");
            application.newBrowser().post("/monitored-payments");

            FlowRefusal blocked = heard.poll(10, TimeUnit.SECONDS);
            FlowRefusal monitored = heard.poll(10, TimeUnit.SECONDS);

            requireRefusal(blocked, 1, "Flow 1", "payments", true);
            assertThat(blocked.time()).isBetween(begin, Instant.now());
            requireRefusal(monitored, 2, "Flow 2", "monitored-payments", false);
            assertThat(heard).isEmpty();
        }
    }

    private static void requireRefusal(FlowRefusal refusal, long id, String flow, String stage, boolean blocked) {
        assertThat(refusal.flowId()).isEqualTo(id);
        assertThat(refusal.flowName()).isEqualTo(flow);
        assertThat(refusal.stageName()).isEqualTo(stage);
        assertThat(refusal.reason()).isEqualTo(RefusalReason.NO_RUN);
        assertThat(refusal.blocked()).isEqualTo(blocked);
    }

    @Test
    void whenListenerFails_thenRequestIsAnsweredAndLogSaysIt(CapturedOutput output) throws InterruptedException {
        try (TestApplication application = TestApplication.start(FLOWS, Listeners.class)) {
            for (int i = 0; i < 3; i++) {
                assertThat(application.newBrowser().post("/payments").statusCode())
                        .isEqualTo(409);
                // The listener after the broken one still hears it.
                assertThat(heard.poll(10, TimeUnit.SECONDS)).isNotNull();
            }
            assertThat(output.getOut().split("The FlowRefusalListener ")).hasSize(2);
        }
    }

    @Test
    void whenListenerNeverReturns_thenRequestsGoOnAndMetricCountsWhatItMissed(CapturedOutput output) {
        try (TestApplication application = TestApplication.start(FLOWS, StuckListener.class, Monitoring.PROPERTIES)) {
            Browser user = application.newBrowser();
            for (int i = 0; i < MORE_THAN_CAN_WAIT; i++) {
                assertThat(user.post("/monitored-payments").statusCode()).isEqualTo(200);
            }

            // One is with the listener, and 1,000 are waiting.
            assertThat(new Monitoring(application).metric("guardian_refusals_dropped_total"))
                    .isEqualTo(MORE_THAN_CAN_WAIT - 1_001);
            assertThat(output.getOut().split("The FlowRefusalListeners are too slow"))
                    .hasSize(2);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Listeners {

        private static final BlockingQueue<FlowRefusal> HEARD = new LinkedBlockingQueue<>();

        @Bean
        @Order(1)
        FlowRefusalListener brokenListener() {
            return refusal -> {
                throw new IllegalStateException("This listener fails");
            };
        }

        @Bean
        @Order(2)
        FlowRefusalListener workingListener() {
            return HEARD::add;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class StuckListener {

        @Bean
        FlowRefusalListener stuckListener() {
            return refusal -> {
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            };
        }
    }
}
