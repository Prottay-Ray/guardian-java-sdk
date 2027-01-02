package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/*
 * Version 2 waits until all instances have it, and then the instances hear of its start one after the other. Until then
 * it changes nothing, and afterwards each of them checks the runs of both.
 */
class WaitingVersionTest {

    private static final Map<String, String> NOBODY = Map.of();

    private final World world = new World();
    private TestConfiguration late;
    private FlowGuard first;
    private FlowGuard second;

    // The first instance knows that version 2 has started, and for the second one it still waits.
    private void startOnlyInFirst(FlowBuilder version1, FlowBuilder version2) {
        world.publish(version2.version(2, 2), version1.version(1, 2));
        late = new TestConfiguration(
                version2.version(2, 1).waiting(2).build(),
                version1.version(1, 1).waiting(2).build());
        first = world.newInstance();
        second = world.newInstance(late);
    }

    @Test
    void whenInstancesSwitchOneAfterTheOther_thenRunsOfBothVersionsGoOnInEach() {
        startOnlyInFirst(
                flow(1).stage("book").stage("pay").stage("confirm"),
                flow(1).stage("book").stage("insure").stage("pay").stage("confirm"));

        Map<String, String> older = pass(second, NOBODY, "book");
        older = pass(first, older, "pay");
        pass(second, older, "confirm");
        assertThat(late.startedElsewhere).isEmpty();

        Map<String, String> newer = pass(first, NOBODY, "book");
        newer = pass(second, newer, "insure");
        newer = pass(first, newer, "pay");
        pass(second, newer, "confirm");

        assertThat(world.refused).isEmpty();
        assertThat(late.startedElsewhere)
                .as("the second instance asks for the start, once for these settings")
                .containsOnly("snapshot");
    }

    // In the second instance, version 2 only waits. So nothing protects its new stage there yet.
    @Test
    void whenOlderRunComesToNewStage_thenOnlyInstancesThatSwitchedRefuseIt() {
        startOnlyInFirst(
                flow(1).stage("book").stage("pay"),
                flow(1).stage("book").stage("insure").stage("pay"));
        Map<String, String> older = pass(second, NOBODY, "book");

        assertThat(World.send(second, older, "insure")).as("no stage yet").isEmpty();
        assertThat(blockedWith(first, older, "insure")).contains(Verdict.RUN_NOT_FOUND);

        pass(first, older, "pay");
    }

    @Test
    void whenVersionOnlyWaits_thenItsRulesDoNotCountForAnybody() {
        startOnlyInFirst(
                flow(1).stage("book").stage("pay"),
                flow(1).stage("book", "requestValidator", "false")
                        .stage("insure")
                        .stage("pay"));

        assertThat(World.send(second, NOBODY, "insure")).isEmpty();
        pass(second, pass(second, NOBODY, "book"), "pay");
        assertThat(world.refused).isEmpty();
        assertThat(late.askedForRefresh).hasValue(0);
    }

    // Redis is down, and only the version that waits needs it.
    @Test
    void whenWaitingVersionNeedsStoreThatIsDown_thenNoRequestAsksForIt() {
        startOnlyInFirst(flow(1).stage("pay").stage("confirm"), withWebhook());
        world.redis.isDown = true;

        assertThat(World.send(second, NOBODY, "webhook")).isEmpty();
        pass(second, pass(second, NOBODY, "pay"), "confirm");
        assertThat(world.refused).isEmpty();
    }

    // The same in an application without Redis, for which the version waits in vain.
    @Test
    void whenThisApplicationHasNoStoreForWaitingVersion_thenNothingChanges() {
        startOnlyInFirst(flow(1).stage("pay").stage("confirm"), withWebhook());
        second = withoutStore(late);

        assertThat(World.send(second, NOBODY, "webhook")).isEmpty();
        pass(second, pass(second, NOBODY, "pay"), "confirm");
    }

    // Both versions look for their run with the same request, so there is one question to the store for both.
    @Test
    void whenWebhookComesToInstanceThatHasNotSwitched_thenItFindsTheRunOfTheNewVersion() {
        startOnlyInFirst(withWebhook(), withWebhook().stage("rate"));
        GuardedRequest payment = World.send(first, NOBODY, "pay").orElseThrow();
        payment.context().put("id", "p-1");
        World.succeed(payment, NOBODY);

        GuardedRequest webhook = webhook(second, "p-1").orElseThrow();

        assertThat(webhook.blockedWith()).isEmpty();
    }

    @Test
    void whenOnlyTheWaitingVersionCannotIdentifyItsCaller_thenRequestPasses() {
        startOnlyInFirst(
                flow(1).stage("book").stage("pay"),
                flow(1).stage("book").stage("insure").stage("pay"));

        Optional<GuardedRequest> request = second.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/insure", "body", Map.of()),
                new RequestCookies(NOBODY, 0),
                Caller.from(() -> {
                    throw new IllegalStateException("Nobody may ask for the user");
                })));

        assertThat(request).isEmpty();
    }

    // Every request is compared with the version that waits, and only its own stages need the cookie.
    @Test
    void whenCookiesCannotBeRead_thenOnlyRequestsOfTheFlowNoticeIt() {
        startOnlyInFirst(
                flow(1).stage("book").stage("pay"),
                flow(1).stage("book").stage("insure").stage("pay"));

        assertThat(checkWithBrokenCookies("somewhere-else")).isEmpty();
        assertThat(checkWithBrokenCookies("book").orElseThrow().blockedWith()).contains(Verdict.UNAVAILABLE);
        assertThat(checkWithBrokenCookies("insure").orElseThrow().blockedWith()).contains(Verdict.UNAVAILABLE);
    }

    private Optional<GuardedRequest> checkWithBrokenCookies(String stage) {
        return second.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", Map.of()),
                RequestCookies.readWhenNeeded(
                        () -> {
                            throw new IllegalArgumentException("A strange cookie");
                        },
                        () -> 0),
                Caller.notAsked()));
    }

    // The cookie only says where the run is, but it has to tell a version that comes later from one that is gone.
    @Test
    void whenRunInRedisHasUnknownVersion_thenTimeSaysWhetherItIsOnlyNew() {
        startOnlyInFirst(flowWithStore(), flowWithStore());
        Map<String, String> cookies = pass(first, NOBODY, "book");
        TestConfiguration without =
                new TestConfiguration(flowWithStore().version(1, 1).build());
        FlowGuard third = world.newInstance(without);

        without.askedAt = Instant.ofEpochMilli(world.milliseconds());
        assertThat(blockedWith(third, cookies, "pay")).contains(Verdict.UNAVAILABLE);
        assertThat(without.askedForRefresh).hasValue(1);

        without.askedAt = without.askedAt.plusSeconds(6);
        assertThat(blockedWith(third, cookies, "pay")).contains(Verdict.RUN_NOT_FOUND);
    }

    private static FlowBuilder flowWithStore() {
        return flow(1).stage("book", "storagePolicy", "SERVER").stage("pay");
    }

    private static FlowBuilder withWebhook() {
        return flow(1).stage("pay", "storagePolicy", "SERVER", "indexParams", "{'payment': [context.id]}")
                .stage(
                        "webhook",
                        "storagePolicy",
                        "SERVER",
                        "resolutionPolicy",
                        "IDENTIFIER_ONLY",
                        "lookupParams",
                        "{'payment': [request.body.id]}")
                .stage("confirm");
    }

    private static Optional<GuardedRequest> webhook(FlowGuard instance, String id) {
        return instance.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/webhook", "body", Map.of("id", id)),
                new RequestCookies(NOBODY, 0),
                Caller.notAsked()));
    }

    private static FlowGuard withoutStore(TestConfiguration known) {
        return new FlowGuard(
                known,
                new StorageSettings(
                        TestKeys.ring("k1"), new CookieSettings(null, true, 4_096, 7_168), RedisStores.none(), 16_384),
                Clock.systemUTC(),
                DecisionListener.all(List.of()),
                new LimitedLog());
    }

    private static Optional<Verdict> blockedWith(FlowGuard instance, Map<String, String> cookies, String stage) {
        return World.send(instance, cookies, stage).orElseThrow().blockedWith();
    }

    private static Map<String, String> pass(FlowGuard instance, Map<String, String> cookies, String stage) {
        GuardedRequest request = World.send(instance, cookies, stage).orElseThrow();
        assertThat(request.blockedWith()).as(stage).isEmpty();
        return World.succeed(request, cookies);
    }
}
