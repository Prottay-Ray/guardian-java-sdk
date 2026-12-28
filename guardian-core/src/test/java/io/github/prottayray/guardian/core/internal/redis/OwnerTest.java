package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.UnknownCallerException;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Runs that belong to a user. Decision 23 has the rules. */
class OwnerTest {

    private static final String ALICE = "alice@example.com";
    private static final String BOB = "bob@example.com";
    private static final String NOBODY = null;
    private static final Map<String, String> NO_COOKIES = Map.of();

    private final Logger logger = (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian");
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private World world;
    private FlowGuard instance;
    /** The cookies of the browser in which the flow started. Everybody in these tests can steal them. */
    private Map<String, String> cookies = new HashMap<>();

    @BeforeEach
    void readLog() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void requireThatNobodyLearnsNames() {
        logger.detachAppender(lines);
        assertThat(messages()).noneMatch(line -> line.contains("example.com"));
        world.redis.entries.forEach(
                (key, entry) -> assertThat(key + entry.fields()).doesNotContain("example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenSomebodyElseHasTheCookie_thenThereIsNoRunForThem(String storage) {
        use(booking(storage));
        pass(ALICE, "book");

        for (String thief : new String[] {BOB, NOBODY, " ", ALICE.toUpperCase(java.util.Locale.ROOT)}) {
            GuardedRequest request = send(thief, cookies, "pay");
            assertThat(request.blockedWith()).as(thief).contains(Verdict.RUN_NOT_FOUND);
            assertThat(request.canMoveRuns()).isFalse();
            assertThat(request.context().get("id", String.class)).isEmpty();
        }

        assertThat(messages())
                .anyMatch(line -> line.endsWith("its run belongs to another user than the one who is signed in"))
                .anyMatch(line -> line.endsWith("its run belongs to a user, and nobody is signed in"));
        pass(ALICE, "pay", "confirm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenRunBelongsToSomebodyElse_thenItIsNoExcuseForAnotherFlow(String storage) {
        use(
                flow(1).sharingRequests().stage("hotel").stage("pay"),
                flow(2).stage("tour", "storagePolicy", storage).stage("pay"));
        pass(ALICE, "tour");

        assertThat(send(BOB, cookies, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send(NOBODY, cookies, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass(ALICE, "pay");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenUserSignsInHalfway_thenRunBelongsToThemFromThenOn(String storage) {
        use(booking(storage));
        pass(NOBODY, "book");

        pass(ALICE, "pay");

        assertThat(send(NOBODY, cookies, "confirm").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send(BOB, cookies, "confirm").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass(ALICE, "confirm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenStageOfUserFails_thenRunStillBelongsToNobody(String storage) {
        use(booking(storage));
        pass(NOBODY, "book");

        send(ALICE, cookies, "pay").complete(500, Map.of());

        pass(BOB, "pay", "confirm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenNobodyIsEverSignedIn_thenEverythingWorksAsWithoutOwners(String storage) {
        use(booking(storage));

        pass(NOBODY, "book", "pay", "confirm");
    }

    @ParameterizedTest
    @CsvSource({"CLIENT, SERVER", "SERVER, CLIENT"})
    void whenRunMovesToAnotherStorage_thenItKeepsItsOwner(String first, String second) {
        use(flow(1).stage("book", "storagePolicy", first)
                .stage("pay", "storagePolicy", second)
                .stage("check", "storagePolicy", first)
                .stage("confirm"));
        pass(ALICE, "book");
        for (String stage : List.of("pay", "check", "confirm")) {
            assertThat(send(BOB, cookies, stage).blockedWith()).as(stage).contains(Verdict.RUN_NOT_FOUND);
            pass(ALICE, stage);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenAnotherUserStartsTheFlow_thenTheyGetTheirOwnRun(String storage) {
        use(booking(storage));
        pass(ALICE, "book");
        Map<String, String> ofAlice = cookies;

        pass(BOB, "book");

        assertThat(send(ALICE, cookies, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass(BOB, "pay", "confirm");
        cookies = ofAlice;
        pass(ALICE, "pay", "confirm");
    }

    @Test
    void whenRequestOfTheOwnerIsBeingHandled_thenOnlyTheyLearnThatTheRunIsBusy() {
        use(booking("SERVER"));
        pass(ALICE, "book");
        GuardedRequest first = send(ALICE, cookies, "pay");
        assertThat(first.blockedWith()).isEmpty();

        assertThat(send(ALICE, cookies, "pay").blockedWith()).contains(Verdict.BUSY);
        assertThat(send(BOB, cookies, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send(NOBODY, cookies, "pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);

        cookies = World.succeed(first, cookies);
        pass(ALICE, "confirm");
    }

    /** The order that a race can have. RedisTest lets two users really send at the same moment. */
    @Test
    void whenTwoUsersWantTheSameRun_thenOnlyTheFirstOneGetsIt() {
        use(booking("SERVER"));
        pass(NOBODY, "book");
        FlowGuard other = world.newInstance();
        GuardedRequest alice = send(ALICE, cookies, "pay");

        assertThat(send(other, caller(BOB), cookies, "pay", Map.of()).blockedWith())
                .contains(Verdict.BUSY);
        cookies = World.succeed(alice, cookies);

        assertThat(send(other, caller(BOB), cookies, "confirm", Map.of()).blockedWith())
                .contains(Verdict.RUN_NOT_FOUND);
        pass(ALICE, "confirm");
    }

    @Test
    void whenLookupFindsRunOfSomebodyElse_thenItLooksLikeNoRun() {
        use(payments());
        GuardedRequest payment = send(ALICE, NO_COOKIES, "pay");
        payment.context().put("id", "p-1");
        cookies = World.succeed(payment, NO_COOKIES);

        int before = world.redis.calls;
        assertThat(lookup(BOB, "unknown").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        int callsWithoutRun = world.redis.calls - before;
        GuardedRequest guess = lookup(BOB, "p-1");
        assertThat(guess.blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(guess.context().get("id", String.class)).isEmpty();
        assertThat(world.redis.calls - before - callsWithoutRun).isEqualTo(callsWithoutRun);

        GuardedRequest own = lookup(ALICE, "p-1");
        assertThat(own.blockedWith()).isEmpty();
        assertThat(lookup(BOB, "p-1").blockedWith()).as("while it is busy").contains(Verdict.RUN_NOT_FOUND);
        own.abandon();
        GuardedRequest webhook = lookup(NOBODY, "p-1");
        assertThat(webhook.blockedWith()).isEmpty();
        assertThat(webhook.complete(200, Map.of())).isEmpty();

        assertThat(send(BOB, cookies, "confirm").blockedWith())
                .as("after the webhook")
                .contains(Verdict.RUN_NOT_FOUND);
        pass(ALICE, "confirm");
    }

    @Test
    void whenUserFindsRunOfNobodyByLookup_thenItDoesNotBecomeTheirs() {
        use(payments());
        GuardedRequest payment = send(NOBODY, NO_COOKIES, "pay");
        payment.context().put("id", "p-1");
        cookies = World.succeed(payment, NO_COOKIES);

        GuardedRequest guess = lookup(BOB, "p-1");
        assertThat(guess.blockedWith()).isEmpty();
        assertThat(guess.complete(200, Map.of())).isEmpty();

        pass(ALICE, "confirm");
    }

    @ParameterizedTest
    @CsvSource({"MONITOR, CLIENT", "MONITOR, SERVER", "CONTEXT_ONLY, CLIENT", "CONTEXT_ONLY, SERVER"})
    void whenFlowIsNotEnforced_thenAnotherUserPassesButSeesAndChangesNothing(String mode, String storage) {
        use(booking(storage).mode(mode));
        pass(ALICE, "book");

        GuardedRequest request = send(BOB, cookies, "pay");

        assertThat(request.blockedWith()).isEmpty();
        assertThat(request.canMoveRuns()).isFalse();
        assertThat(request.context().get("id", String.class)).isEmpty();
        assertThat(request.complete(200, Map.of())).isEmpty();
        assertThat(send(ALICE, cookies, "pay").context().get("id", String.class))
                .contains("b-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenAnotherInstanceDoesNotKnowUsers_thenRunKeepsItsOwnerAndLogWarnsOnce(String storage) {
        use(flow(1).stage("book", "storagePolicy", storage)
                .stage("pay", "storagePolicy", storage)
                .stage("check", "storagePolicy", storage)
                .stage("confirm"));
        FlowGuard without = world.newInstance();
        pass(ALICE, "book");

        for (String stage : List.of("pay", "check")) {
            GuardedRequest request = send(without, Caller.notAsked(), cookies, stage, Map.of());
            assertThat(request.blockedWith()).isEmpty();
            cookies = World.succeed(request, cookies);
        }

        assertThat(messages())
                .filteredOn(line -> line.contains("All services of a flow need guardian.run.owner"))
                .hasSize(1);
        assertThat(send(BOB, cookies, "confirm").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass(ALICE, "confirm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenOwnersAreTurnedOn_thenOldRunsTakeTheFirstUser(String storage) {
        use(booking(storage));
        GuardedRequest booking = send(instance, Caller.notAsked(), cookies, "book", Map.of());
        cookies = World.succeed(booking, cookies);

        pass(ALICE, "pay");

        assertThat(send(BOB, cookies, "confirm").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenApplicationCannotSayWhoItIs_thenNobodyIsTreatedAsNobody() {
        Caller broken = Caller.from(() -> {
            throw new UnknownCallerException("its provider failed");
        });
        use(booking("CLIENT"));

        assertThat(send(instance, broken, NO_COOKIES, "book", Map.of()).blockedWith())
                .contains(Verdict.UNAVAILABLE);

        use(booking("CLIENT").mode("MONITOR"));
        assertThat(send(instance, broken, NO_COOKIES, "book", Map.of()).blockedWith())
                .isEmpty();
        use(booking("CLIENT").mode("CONTEXT_ONLY"));
        assertThat(instance.check(request(broken, NO_COOKIES, "book", Map.of())))
                .isEmpty();
        assertThat(messages())
                .contains("Requests of flow \"Flow 1\" (ID 1) cannot be checked, because its provider failed");
    }

    @Test
    void whenRequestBelongsToSeveralFlowsOrNone_thenApplicationIsAskedOnceOrNever() {
        use(booking("CLIENT"), flow(2).stage("choose").stage("pay"));
        AtomicInteger asked = new AtomicInteger();
        Caller caller = Caller.from(() -> {
            asked.incrementAndGet();
            return Optional.of(ALICE);
        });

        assertThat(instance.check(request(caller, NO_COOKIES, "elsewhere", Map.of())))
                .isEmpty();
        assertThat(asked).hasValue(0);
        send(instance, caller, NO_COOKIES, "pay", Map.of());

        assertThat(asked).hasValue(1);
    }

    private static FlowBuilder booking(String storage) {
        return flow(1).stage("book", "storagePolicy", storage)
                .stage("pay", "storagePolicy", storage)
                .stage("confirm");
    }

    private static FlowBuilder payments() {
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

    private void use(FlowBuilder... flows) {
        world = new World(flows);
        instance = world.newInstance();
    }

    private static Caller caller(String user) {
        return Caller.from(() -> Optional.ofNullable(user));
    }

    private GuardedRequest lookup(String user, String id) {
        return send(instance, caller(user), NO_COOKIES, "webhook", Map.of("id", id));
    }

    private GuardedRequest send(String user, Map<String, String> sent, String stage) {
        return send(instance, caller(user), sent, stage, Map.of());
    }

    private static GuardedRequest send(
            FlowGuard to, Caller caller, Map<String, String> sent, String stage, Map<String, ?> body) {
        return to.check(request(caller, sent, stage, body)).orElseThrow();
    }

    private static IncomingRequest request(Caller caller, Map<String, String> sent, String stage, Map<String, ?> body) {
        return new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", body),
                new RequestCookies(Map.copyOf(sent), 0),
                caller);
    }

    /** Sends requests that all have to pass. */
    private void pass(String user, String... stages) {
        for (String stage : stages) {
            GuardedRequest request = send(user, cookies, stage);
            assertThat(request.blockedWith()).as(stage).isEmpty();
            request.context().put("id", "b-1");
            cookies = World.succeed(request, cookies);
        }
    }

    private List<String> messages() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
