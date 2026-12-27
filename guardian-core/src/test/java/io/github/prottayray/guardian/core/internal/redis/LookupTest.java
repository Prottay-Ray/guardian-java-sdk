package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.spring.test.internal.MemoryEntry;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Requests without a cookie that find their run by a value. Decision 30 has the rules. */
class LookupTest {

    private static final String PAYMENT = "{'payment': [context.id]}";
    private static final String WANTED = "{'payment': [request.body.id]}";
    private static final Map<String, String> NOBODY = Map.of();

    private World world = new World(payments("IDENTIFIER_ONLY"));
    private FlowGuard instance = world.newInstance();

    /** The stage "webhook" finds the run of the stage "pay", and "confirm" is again for the browser. */
    private static FlowBuilder payments(String resolutionPolicy) {
        return flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage(
                        "webhook",
                        "storagePolicy",
                        "SERVER",
                        "resolutionPolicy",
                        resolutionPolicy,
                        "lookupParams",
                        WANTED)
                .stage("confirm");
    }

    private void use(FlowBuilder... flows) {
        world = new World(flows);
        instance = world.newInstance();
    }

    private Optional<GuardedRequest> check(String stage, Map<String, String> cookies, Map<String, ?> body) {
        return instance.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", body),
                new RequestCookies(Map.copyOf(cookies), 0),
                Caller.notAsked()));
    }

    private GuardedRequest send(String stage, Map<String, String> cookies, Map<String, ?> body) {
        return check(stage, cookies, body).orElseThrow();
    }

    private GuardedRequest webhook(Object id) {
        return send("webhook", NOBODY, Map.of("id", id));
    }

    /** Lets a new browser pay, and returns its cookies. */
    private Map<String, String> pay(Object id) {
        GuardedRequest payment = send("pay", NOBODY, Map.of());
        assertThat(payment.blockedWith()).isEmpty();
        payment.context().put("id", id);
        return World.succeed(payment, NOBODY);
    }

    @Test
    void whenWebhookKnowsTheValue_thenItsStageCountsAndTheBrowserGoesOnWithItsOldCookie() {
        Map<String, String> browser = pay("p-1");
        assertThat(send("confirm", browser, Map.of()).blockedWith()).contains(Verdict.VIOLATION);

        GuardedRequest webhook = webhook("p-1");

        assertThat(webhook.blockedWith()).isEmpty();
        assertThat(webhook.context().get("id", String.class)).contains("p-1");
        assertThat(webhook.complete(200, Map.of()))
                .as("cookies for the webhook")
                .isEmpty();
        GuardedRequest confirm = send("confirm", browser, Map.of());
        assertThat(confirm.blockedWith()).isEmpty();
        assertThat(World.succeed(confirm, browser)).isEmpty();
    }

    @Test
    void whenLookupDoesTheLastStage_thenRunEndsAndNoCookieChanges() {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage("webhook", "resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", WANTED));
        pay("p-1");

        assertThat(webhook("p-1").complete(200, Map.of())).isEmpty();

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(world.redis.entries.keySet()).noneMatch(key -> key.contains(":run:") || key.contains(":index:"));
    }

    @Test
    void whenNobodyHasTheValue_thenNothingIsWritten() {
        pay("p-1");
        Set<String> before = new HashSet<>(world.redis.entries.keySet());
        Map<String, Map<String, String>> content = new HashMap<>();
        world.redis.entries.forEach((key, entry) -> content.put(key, Map.copyOf(entry.fields())));

        assertThat(webhook("p-2").blockedWith()).contains(Verdict.RUN_NOT_FOUND);

        assertThat(world.redis.entries.keySet()).isEqualTo(before);
        world.redis.entries.forEach((key, entry) -> assertThat(entry.fields()).isEqualTo(content.get(key)));
    }

    @Test
    void whenTwoRunsHaveTheValue_thenNobodyGetsEitherUntilOnlyOneIsLeft() {
        Map<String, String> first = pay("p-1");
        world.waitFor(Duration.ofHours(1));
        pay("p-1");

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send("confirm", first, Map.of()).blockedWith()).contains(Verdict.VIOLATION);

        world.waitFor(Duration.ofHours(23).plusMinutes(1));
        assertThat(webhook("p-1").blockedWith()).isEmpty();
    }

    /** The answers and the number of questions to Redis are the same, so a guess shows nothing. */
    @Test
    void whenRunExistsButCannotBeUsed_thenItLooksLikeNoRun() {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage(
                        "webhook",
                        "storagePolicy",
                        "SERVER",
                        "resolutionPolicy",
                        "IDENTIFIER_ONLY",
                        "lookupParams",
                        WANTED,
                        "requestValidator",
                        "request.body.amount == 5",
                        "delayMinMs",
                        "60000")
                .stage("confirm"));
        pay("p-1");
        pay("twice");
        pay("twice");

        assertThat(callsFor(Map.of("id", "unknown", "amount", 5), Verdict.RUN_NOT_FOUND))
                .isEqualTo(callsFor(Map.of("id", "twice", "amount", 5), Verdict.RUN_NOT_FOUND))
                .isEqualTo(callsFor(Map.of("id", "p-1", "amount", 5), Verdict.LOOKUP_REFUSED))
                .isEqualTo(callsFor(Map.of("id", "p-1", "amount", 4), Verdict.LOOKUP_REFUSED))
                .isEqualTo(2);

        world.waitFor(Duration.ofMinutes(2));
        GuardedRequest first = send("webhook", NOBODY, Map.of("id", "p-1", "amount", 5));
        assertThat(first.blockedWith()).isEmpty();
        assertThat(callsFor(Map.of("id", "p-1", "amount", 5), Verdict.LOOKUP_REFUSED))
                .as("while the first request is handled")
                .isEqualTo(2);
    }

    private int callsFor(Map<String, ?> body, Verdict verdict) {
        int before = world.redis.calls;
        assertThat(send("webhook", NOBODY, body).blockedWith()).contains(verdict);
        return world.redis.calls - before;
    }

    @Test
    void whenHandlerRefusesTheCaller_thenRunStaysWhereItWas() {
        pay("p-1");

        assertThat(webhook("p-1").complete(401, Map.of())).isEmpty();

        assertThat(webhook("p-1").blockedWith()).isEmpty();
    }

    @Test
    void whenStageMovesOn_thenOnlyItsNewValuesFindTheRun() {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT, "repeatMax", "2")
                .connect(1, 1)
                .stage("webhook", "resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", WANTED));
        Map<String, String> browser = pay("p-1");
        GuardedRequest again = send("pay", browser, Map.of());
        again.context().put("id", "p-2");
        World.succeed(again, browser);

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(webhook("p-2").blockedWith()).isEmpty();
    }

    @Test
    void whenRunMovesToTheCookie_thenNoLookupFindsIt() {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage("choose")
                .stage("webhook", "resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", WANTED));
        Map<String, String> browser = pay("p-1");

        World.succeed(send("choose", browser, Map.of()), browser);

        assertThat(world.redis.entries.keySet()).noneMatch(key -> key.contains(":index:"));
        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    /** As if the search had come just before the run moved on. */
    @Test
    void whenRunMovedOnAfterTheSearch_thenItIsNotFound() {
        Map<String, String> browser = pay("p-1");
        String name = world.redis.entries.keySet().stream()
                .filter(key -> key.contains(":index:"))
                .findFirst()
                .orElseThrow();
        MemoryEntry index = world.redis.entries.get(name);
        Map<String, String> members = Map.copyOf(index.fields());
        webhook("p-1").complete(200, Map.of());
        assertThat(world.redis.entries).doesNotContainKey(name);
        index.fields().putAll(members);
        world.redis.entries.put(name, index);

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);

        assertThat(send("confirm", browser, Map.of()).blockedWith())
                .as("the lock ended")
                .isEmpty();
    }

    @Test
    void whenBrowserHasCookie_thenCookieOrIdentifierDoesNotLookForAnotherRun() {
        use(payments("COOKIE_OR_IDENTIFIER"));
        Map<String, String> mine = pay("mine");
        pay("other");

        GuardedRequest withCookie = send("webhook", mine, Map.of("id", "other"));
        assertThat(withCookie.context().get("id", String.class)).contains("mine");
        withCookie.abandon();

        Map<String, String> unreadable = new HashMap<>(mine);
        unreadable.replaceAll((name, value) -> "changed");
        assertThat(send("webhook", unreadable, Map.of("id", "other")).blockedWith())
                .contains(Verdict.RUN_NOT_FOUND);
        assertThat(webhook("other").context().get("id", String.class)).contains("other");
    }

    @Test
    void whenIdentifierOnly_thenCookieOfAnotherRunDoesNotMatter() {
        Map<String, String> mine = pay("mine");
        pay("other");

        GuardedRequest request = send("webhook", mine, Map.of("id", "other"));

        assertThat(request.context().get("id", String.class)).contains("other");
        assertThat(World.succeed(request, mine)).isEqualTo(mine);
    }

    @Test
    void whenTypesDiffer_thenValuesDoNotMatch() {
        pay(5);

        assertThat(webhook("5").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(webhook(5L).blockedWith()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{'payment': [request.body.missing]}",
                "{'payment': ['']}",
                "{'payment': []}",
                "{'payment': [1.5]}",
                "{'payment': [null]}",
                "{'payment': [[request.body.id]]}",
                "{}"
            })
    void whenLookupHasNoUsableValue_thenThereIsNoRunAndRedisIsNotAsked(String lookup) {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage("webhook", "resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", lookup));
        pay("p-1");
        int calls = world.redis.calls;

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);

        assertThat(world.redis.calls).isEqualTo(calls);
    }

    @Test
    void whenIndexParametersFail_thenRunMovesOnAndOnlyTheCookieFindsIt() {
        use(flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage("webhook", "resolutionPolicy", "COOKIE_OR_IDENTIFIER", "lookupParams", WANTED));
        Map<String, String> browser = World.succeed(send("pay", NOBODY, Map.of()), NOBODY);

        assertThat(world.redis.entries.keySet()).noneMatch(key -> key.contains(":index:"));
        assertThat(webhook("p-1").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send("webhook", browser, Map.of("id", "p-1")).blockedWith()).isEmpty();
    }

    @Test
    void whenAllValuesOfOneGroupMatch_thenRunIsFound() {
        use(flow(1).stage(
                        "pay",
                        "storagePolicy",
                        "SERVER",
                        "indexParams",
                        "{'order': [context.id, true], 'payment': ['x', context.id]}")
                .stage(
                        "webhook",
                        "resolutionPolicy",
                        "IDENTIFIER_ONLY",
                        "lookupParams",
                        "{'order': [request.body.id, false], 'payment': [request.body.shop, request.body.id]}"));
        pay("p-1");

        assertThat(send("webhook", NOBODY, Map.of("id", "p-1", "shop", "y")).blockedWith())
                .contains(Verdict.RUN_NOT_FOUND);
        assertThat(send("webhook", NOBODY, Map.of("id", "p-1", "shop", "x")).blockedWith())
                .isEmpty();
    }

    @Test
    void whenNewVersionLooksForAnotherValue_thenRunsOfBothVersionsAreFound() {
        pay("p-1");
        FlowBuilder next = flow(1).version(2, 2)
                .stage("pay", "storagePolicy", "SERVER", "indexParams", "{'charge': [context.id]}")
                .stage(
                        "webhook",
                        "resolutionPolicy",
                        "IDENTIFIER_ONLY",
                        "lookupParams",
                        "{'charge': [request.body.charge]}");
        world.publish(payments("IDENTIFIER_ONLY").version(1, 2), next);
        pay("c-2");

        assertThat(send("webhook", NOBODY, Map.of("charge", "c-2")).blockedWith())
                .isEmpty();
        assertThat(webhook("p-1").blockedWith()).isEmpty();
    }

    @Test
    void whenRedisIsDown_thenEveryValueGetsTheSameAnswer() {
        pay("p-1");
        world.redis.isDown = true;

        assertThat(webhook("p-1").blockedWith()).contains(Verdict.UNAVAILABLE);
        assertThat(webhook("p-2").blockedWith()).contains(Verdict.UNAVAILABLE);
    }

    @Test
    void whenModeIsMonitor_thenRequestIsNeverBlockedAndUnknownRunsAreNotTouched() {
        use(payments("IDENTIFIER_ONLY").mode("MONITOR"));
        pay("p-1");

        GuardedRequest unknown = webhook("p-2");
        assertThat(unknown.blockedWith()).isEmpty();
        assertThat(unknown.canMoveRuns()).isFalse();
        assertThat(webhook("p-1").complete(200, Map.of())).isEmpty();
    }

    /** The stage "webhook" by its path alone, and "refund" on the same path only with a certain body. */
    private static FlowBuilder paymentsWithRefund() {
        return flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", PAYMENT)
                .stage("webhook", "resolutionPolicy", "IDENTIFIER_ONLY", "lookupParams", WANTED)
                .separateStage(
                        "refund", "requestMatcher", "request.path == '/webhook' && request.body.type == 'refund'")
                .connect(1, 3);
    }

    @Test
    void whenAnotherMatcherFails_thenRequestIsBlockedWithAndWithoutRun() {
        use(paymentsWithRefund());
        Map<String, String> browser = pay("p-1");

        // The body has no type, so nobody knows whether the request is a refund.
        assertThat(webhook("p-1").blockedWith()).contains(Verdict.VIOLATION);
        assertThat(webhook("p-2").blockedWith()).contains(Verdict.VIOLATION);
        assertThat(send("webhook", browser, Map.of("id", "p-1")).blockedWith()).contains(Verdict.VIOLATION);

        assertThat(send("webhook", NOBODY, Map.of("id", "p-1", "type", "payment"))
                        .blockedWith())
                .as("the run stayed, and nobody has its lock")
                .isEmpty();
    }

    @Test
    void whenMatcherFailsOnlyInTheVersionOfTheRun_thenItLooksLikeNoRun() {
        use(paymentsWithRefund());
        pay("p-1");
        world.publish(
                paymentsWithRefund().version(1, 2), payments("IDENTIFIER_ONLY").version(2, 2));
        pay("p-2");

        assertThat(callsFor(Map.of("id", "p-1"), Verdict.LOOKUP_REFUSED))
                .isEqualTo(callsFor(Map.of("id", "unknown"), Verdict.RUN_NOT_FOUND));

        assertThat(webhook("p-2").blockedWith())
                .as("an older version does not matter to a newer run")
                .isEmpty();
        assertThat(send("webhook", NOBODY, Map.of("id", "p-1", "type", "payment"))
                        .blockedWith())
                .as("the lock ended")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenAnotherMatcherFailsAndFlowIsNotEnforced_thenRequestPassesAndTheRunStays(String mode) {
        use(paymentsWithRefund().mode(mode));
        Map<String, String> browser = pay("p-1");

        Optional<GuardedRequest> lookedUp = check("webhook", NOBODY, Map.of("id", "p-1"));
        Optional<GuardedRequest> withCookie = check("webhook", browser, Map.of("id", "p-1"));

        assertThat(lookedUp.flatMap(GuardedRequest::blockedWith)).isEmpty();
        assertThat(lookedUp.filter(GuardedRequest::canMoveRuns)).isEmpty();
        assertThat(withCookie.filter(GuardedRequest::canMoveRuns)).isEmpty();
        assertThat(send("webhook", NOBODY, Map.of("id", "p-1", "type", "payment"))
                        .canMoveRuns())
                .isTrue();
    }

    @Test
    void whenValuesAreIndexed_thenRedisDoesNotShowThemAndTheyExpireWithTheRun() {
        pay("p-1");

        assertThat(world.redis.entries).hasSize(3);
        world.redis.entries.forEach((key, entry) -> {
            assertThat(key + entry.fields()).doesNotContain("p-1", "payment");
            assertThat(entry.expiresAt()).isLessThanOrEqualTo(world.milliseconds() + 86_405_000);
        });
    }
}
