package io.github.prottayray.guardian.core.internal.request;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What happens to the requests of a flow when this application can use none of its versions. */
class UncheckableFlowTest {

    private final KeyRing keyRing = TestKeys.ring("k1");
    private final LimitedLog log = new LimitedLog();
    private final Map<String, String> browser = new HashMap<>();
    private final List<FlowResult> refused = new ArrayList<>();
    private final TestConfiguration configuration = new TestConfiguration();

    @Test
    void whenFlowIsEnforced_thenOnlyRequestsForItsStagesAreRefused() {
        configuration.publishWithProblems(unusable(flow(1).stage("book").stage("pay")));

        assertThat(send("book").flatMap(GuardedRequest::blockedWith)).contains(Verdict.UNAVAILABLE);
        assertThat(send("pay").flatMap(GuardedRequest::blockedWith)).contains(Verdict.UNAVAILABLE);
        assertThat(send("other")).isEmpty();
        assertThat(refused).extracting(result -> result.stage().name()).containsExactly("book", "pay");
        assertThat(configuration.askedForRefresh)
                .as("Only a newer SDK helps, so no request asks guardian-server")
                .hasValue(0);
    }

    @Test
    void whenAnotherServiceHasStage_thenItsRequestsPass() {
        configuration.publishWithProblems(
                unusable(flow(1).stage("book").stage("pay", "serviceName", "payment-service")));

        assertThat(send("pay")).isEmpty();
    }

    @Test
    void whenFlowIsMonitored_thenRequestsPassAndAreReported() {
        configuration.publishWithProblems(
                unusable(flow(1).mode("MONITOR").stage("book").stage("pay")));

        assertThat(send("pay").flatMap(GuardedRequest::blockedWith)).isEmpty();
        assertThat(refused)
                .singleElement()
                .satisfies(result -> assertThat(result.isEnforced()).isFalse());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whenFlowChecksNothing_thenRequestsPassInSilence(boolean isContextOnly) {
        FlowBuilder flow = flow(1).stage("book").stage("pay");
        configuration.publishWithProblems(unusable(isContextOnly ? flow.mode("CONTEXT_ONLY") : flow.switchedOff()));

        send("book");

        assertThat(refused).isEmpty();
    }

    @Test
    void whenOneMatcherCannotBeRead_thenOnlyItsStagePasses() {
        configuration.publishWithProblems(flow(1).stage("book")
                .stage("pay", "requestMatcher", "nonsense(")
                .build());

        assertThat(send("book").flatMap(GuardedRequest::blockedWith)).contains(Verdict.UNAVAILABLE);
        assertThat(send("pay")).isEmpty();
    }

    @Test
    void whenMatcherFails_thenRequestIsRefusedAsInAnyFlow() {
        configuration.publishWithProblems(unusable(
                flow(1).stage("book", "requestMatcher", "request.body.id == 1").stage("pay")));

        assertThat(send("other").flatMap(GuardedRequest::blockedWith)).contains(Verdict.VIOLATION);
    }

    @Test
    void whenUserHasRunOfVersionThatStillWorks_thenItGoesOn() {
        configuration.publish(flow(1).version(10, 10).stage("book").stage("pay").build());
        GuardedRequest booking = send("book").orElseThrow();
        booking.complete(200, Map.of()).forEach(change -> browser.put(change.name(), change.value()));

        configuration.publishWithProblems(
                unusable(flow(1).version(11, 11).stage("book").stage("pay").stage("rate")),
                flow(1).version(10, 11).stage("book").stage("pay").build());

        assertThat(send("pay").flatMap(GuardedRequest::blockedWith)).isEmpty();
        assertThat(send("rate").flatMap(GuardedRequest::blockedWith))
                .as("The older version does not know this stage")
                .isEmpty();
    }

    private static SampleFlow unusable(FlowBuilder flow) {
        return flow.build().with("requires", "[\"SOMETHING_NEW\"]");
    }

    private Optional<GuardedRequest> send(String stage) {
        FlowGuard guard = new FlowGuard(
                configuration,
                new StorageSettings(keyRing, new CookieSettings(null, true, 4_096, 7_168), RedisStores.none(), 16_384),
                Clock.systemUTC(),
                new Recorder(),
                log);
        return guard.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", Map.of()),
                new RequestCookies(Map.copyOf(browser), 0),
                Caller.notAsked()));
    }

    /** Remembers what was refused. */
    private final class Recorder implements DecisionListener {

        @Override
        public void refused(FlowResult result) {
            refused.add(result);
        }
    }
}
