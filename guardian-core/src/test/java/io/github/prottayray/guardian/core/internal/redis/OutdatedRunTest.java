package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Problem;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A client sends a state of its run from before a stage that is already done. Only the answer tells this apart from a
 * request without a run. Whatever else happens is the same for both.
 */
class OutdatedRunTest {

    private static final String[] SERVER = {"storagePolicy", "SERVER"};
    private static final String ALICE = "alice";
    private static final String BOB = "bob";

    private World world;
    private FlowGuard instance;
    private Map<String, String> browser = new HashMap<>();
    /** The cookies from before the last stage that {@link #pass} did. */
    private Map<String, String> old = Map.of();

    @Test
    void whenLastStageIsSentAgain_thenItIsOutdatedUntilTheOldStateCouldNotBeUsedAnyway() {
        use(flow(1).stage("book", "ttlMs", "3600000").stage("pay", SERVER));
        pass("book", "pay");

        GuardedRequest again = send(old, "pay");

        assertThat(again.blockedWith()).contains(Verdict.RUN_OUTDATED);
        assertThat(again.canMoveRuns()).isFalse();
        assertThat(world.refused)
                .singleElement()
                .extracting(FlowResult::problem)
                .extracting(Problem::rule)
                .isEqualTo(Rule.OUTDATED);
        world.waitFor(Duration.ofHours(2));
        assertThat(send(old, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenRunHasNotMovedOn_thenItIsNeverOutdated() {
        use(flow(1).stage("book", SERVER).stage("change").stage("pay", SERVER));
        assertThat(send(Map.of(), "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass("book", "change");

        world.redis.entries.clear();

        assertThat(send(browser, "pay").blockedWith())
                .as("Redis has lost its data")
                .contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenOldStateIsSentToFirstStage_thenNewRunStarts() {
        use(flow(1).stage("book", SERVER).stage("change").connect(2, 1).stage("pay", SERVER));
        pass("book", "change");
        Map<String, String> beforeSecondBooking = browser;
        pass("book");

        browser = beforeSecondBooking;
        world.refused.clear();
        pass("book", "change", "pay");

        assertThat(world.refused).isEmpty();
    }

    @Test
    void whenAnotherFlowAllowsTheSharedRequest_thenFlowWithOldStateGivesWay() {
        use(
                flow(1).sharingRequests().stage("hotel").stage("pay", SERVER),
                flow(2).sharingRequests().stage("tour").stage("pay", SERVER));
        pass("hotel", "pay");
        Map<String, String> oldHotel = old;
        assertThat(send(oldHotel, "pay").blockedWith()).as("without a tour").contains(Verdict.RUN_OUTDATED);
        browser = new HashMap<>();
        pass("tour");
        world.refused.clear();

        browser.putAll(oldHotel);
        pass("pay");

        assertThat(world.refused).isEmpty();
    }

    @Test
    void whenFlowDoesNotShareItsRequests_thenItsOldStateStillBlocksThem() {
        use(flow(1).stage("hotel").stage("pay", SERVER), flow(2).stage("tour").stage("pay", SERVER));
        browser = succeed(send(browser, "hotel"));
        browser = succeed(send(browser, "tour"));
        Map<String, String> before = browser;
        pass("pay");
        browser = new HashMap<>();
        pass("tour");

        Map<String, String> cookies = new HashMap<>(before);
        cookies.putAll(browser);

        assertThat(send(cookies, "pay").blockedWith()).contains(Verdict.RUN_OUTDATED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenFlowIsNotEnforced_thenRequestPassesWithoutRun(String mode) {
        use(flow(1).mode(mode).stage("book").stage("pay", SERVER));
        pass("book", "pay");

        GuardedRequest again =
                instance.check(request(Caller.notAsked(), old, "pay", Map.of())).orElse(null);

        if ("CONTEXT_ONLY".equals(mode)) {
            assertThat(world.refused).isEmpty();
        } else {
            assertThat(world.refused).extracting(FlowResult::verdict).containsExactly(Verdict.RUN_OUTDATED);
        }
        if (again != null) {
            assertThat(again.blockedWith()).isEmpty();
            assertThat(again.canMoveRuns()).isFalse();
        }
    }

    /** Otherwise somebody could use an old state of their own run to find out which values exist. */
    @ParameterizedTest
    @ValueSource(strings = {"p-2", "unknown"})
    void whenLookupOfAnotherFlowIsRefused_thenAnswerDoesNotShowWhetherItFoundRun(String guess) {
        String index = "{'payment': [context.id]}";
        use(
                flow(1).stage("book").stage("confirm", SERVER),
                flow(2).stage("pay", "storagePolicy", "SERVER", "indexParams", index)
                        .stage("check", "storagePolicy", "SERVER", "indexParams", index)
                        .stage(
                                "confirm",
                                "resolutionPolicy",
                                "IDENTIFIER_ONLY",
                                "lookupParams",
                                "{'payment': [request.body.id]}"));
        Map<String, String> payer = pay("p-1");
        assertThat(World.succeed(send(payer, "check"), payer)).isNotEmpty();
        pass("book");
        GuardedRequest confirm = confirm(browser, "p-1");
        assertThat(confirm.blockedWith()).isEmpty();
        World.succeed(confirm, browser);
        // It exists, but cannot be confirmed yet.
        pay("p-2");

        assertThat(confirm(Map.of(), guess).blockedWith().orElseThrow())
                .isIn(Verdict.RUN_NOT_FOUND, Verdict.LOOKUP_REFUSED);
        assertThat(confirm(browser, guess).blockedWith()).contains(Verdict.RUN_OUTDATED);
    }

    private Map<String, String> pay(String id) {
        GuardedRequest payment = send(Map.of(), "pay");
        payment.context().put("id", id);
        return World.succeed(payment, Map.of());
    }

    private GuardedRequest confirm(Map<String, String> cookies, String id) {
        return instance.check(request(Caller.notAsked(), cookies, "confirm", Map.of("id", id)))
                .orElseThrow();
    }

    @Test
    void whenRunBelongsToAnotherUser_thenTheyDoNotLearnThatItMovedOn() {
        use(flow(1).stage("book").stage("pay", SERVER));
        browser = succeed(send(ALICE, browser, "book"));
        Map<String, String> stolen = browser;
        succeed(send(ALICE, browser, "pay"));

        assertThat(send(BOB, stolen, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send(null, stolen, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send(ALICE, stolen, "pay").blockedWith()).contains(Verdict.RUN_OUTDATED);
    }

    private void use(FlowBuilder... flows) {
        world = new World(flows);
        instance = world.newInstance();
    }

    private void pass(String... stages) {
        for (String stage : stages) {
            GuardedRequest request = send(browser, stage);
            assertThat(request.blockedWith()).as(stage).isEmpty();
            old = browser;
            browser = succeed(request);
        }
    }

    private Map<String, String> succeed(GuardedRequest request) {
        return World.succeed(request, browser);
    }

    private GuardedRequest send(Map<String, String> cookies, String stage) {
        return World.send(instance, cookies, stage).orElseThrow();
    }

    private GuardedRequest send(String user, Map<String, String> cookies, String stage) {
        return instance.check(request(Caller.from(() -> Optional.ofNullable(user)), cookies, stage, Map.of()))
                .orElseThrow();
    }

    private static IncomingRequest request(
            Caller caller, Map<String, String> cookies, String stage, Map<String, Object> body) {
        return new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", body),
                new RequestCookies(Map.copyOf(cookies), 0),
                caller);
    }
}
