package io.github.prottayray.guardian.core.internal.request;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which version the listeners hear about, for example to count the traffic of each one. */
class DecidingVersionTest {

    private final KeyRing keyRing = TestKeys.ring("k1");
    private final LimitedLog log = new LimitedLog();
    private final Map<String, String> browser = new HashMap<>();
    private final List<String> heard = new ArrayList<>();
    private final TestConfiguration configuration = new TestConfiguration();

    /** The user is in the middle of version 10 when version 11 is published. */
    @BeforeEach
    void bookWithOldVersion() {
        configuration.publish(old().version(10, 10).build());
        send("book", 200);
        heard.clear();
        configuration.publish(
                old().version(10, 11).build(),
                old().version(11, 11).stage("rate").build());
    }

    private static FlowBuilder old() {
        return flow(1).stage("book").stage("pay", "requestValidator", "request.body.id == 1");
    }

    @Test
    void whenRunHasOlderVersion_thenItIsThatOne() {
        send("pay", 200);

        assertThat(heard).containsExactly("allowed 10, run 10", "done 10");
    }

    @Test
    void whenRunStarts_thenItIsTheVersionForNewRuns() {
        browser.clear();

        send("book", 500);

        assertThat(heard).containsExactly("allowed 11, run 11", "not done 11");
    }

    @Test
    void whenRequestHasNoRun_thenItIsTheVersionForNewRuns() {
        browser.clear();

        send("pay", 200);

        assertThat(heard).containsExactly("refused 11, run null");
    }

    /** Only version 11 protects this request. The run of version 10 cannot go on with it. */
    @Test
    void whenRunCannotDoStageOfNewVersion_thenItIsTheVersionForNewRuns() {
        send("rate", 200);

        assertThat(heard).containsExactly("refused 11, run null");
    }

    @Test
    void whenMatcherFails_thenItIsTheVersionWithTheMatcher() {
        FlowBuilder broken = flow(1).stage("book", "requestMatcher", "request.body.none == 1");
        configuration.publish(
                broken.version(10, 11).build(), old().version(11, 11).build());
        send("pay", 200);
        configuration.publish(
                old().version(10, 11).build(), broken.version(11, 11).build());
        browser.clear();
        send("pay", 200);

        assertThat(heard).containsExactly("refused 10, run 10", "refused 11, run null");
    }

    @Test
    void whenVersionOfRunIsNotLoadedYet_thenItIsUnknown() {
        TestConfiguration restarted = new TestConfiguration();
        restarted.publish(old().version(11, 11).build());
        restarted.publishWithoutVersions(
                old().version(10, 11).build(), old().version(11, 11).build());
        send(restarted, "pay", 200);

        assertThat(heard).containsExactly("refused null, run null");
    }

    @Test
    void whenNoVersionCanBeUsed_thenItIsUnknown() {
        TestConfiguration unusable = new TestConfiguration();
        unusable.publishWithProblems(old().build().with("requires", "[\"SOMETHING_NEW\"]"));
        browser.clear();

        send(unusable, "book", 200);

        assertThat(heard).containsExactly("refused null, run null");
    }

    private void send(String stage, int status) {
        send(configuration, stage, status);
    }

    private void send(TestConfiguration flows, String stage, int status) {
        FlowGuard guard = new FlowGuard(
                flows,
                new StorageSettings(keyRing, new CookieSettings(null, true, 4_096, 7_168), RedisStores.none(), 16_384),
                Clock.systemUTC(),
                new Recorder(),
                log);
        guard.check(new IncomingRequest(
                        Map.of("method", "POST", "path", "/" + stage, "body", Map.of("id", 1L)),
                        new RequestCookies(Map.copyOf(browser), 0),
                        Caller.notAsked()))
                .filter(request -> request.blockedWith().isEmpty())
                .ifPresent(request -> request.complete(status, Map.of())
                        .forEach(change -> browser.put(change.name(), change.value())));
    }

    /** Writes down the versions. */
    private final class Recorder implements DecisionListener {

        @Override
        public void allowed(FlowResult result) {
            hear("allowed", result);
        }

        @Override
        public void refused(FlowResult result) {
            hear("refused", result);
        }

        private void hear(String says, FlowResult result) {
            heard.add(says + " " + result.versionNumber() + ", run " + result.versionOfRun());
        }

        @Override
        public void handled(Flow flow, StageExecution execution, Rule failed) {
            heard.add((failed == null ? "done " : "not done ")
                    + execution.version().number());
        }
    }
}
