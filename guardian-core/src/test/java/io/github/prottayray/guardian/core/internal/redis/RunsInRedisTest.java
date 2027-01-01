package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RunsInRedisTest {

    private static final String[] SERVER = {"storagePolicy", "SERVER"};

    private static final String[] LIMITED = {"delayMinMs", "60000", "delayMaxMs", "120000"};

    private Map<String, String> browser = new HashMap<>();
    private World world;
    private FlowGuard instance;

    @ParameterizedTest
    @CsvSource({
        "CLIENT, CLIENT, CLIENT, 0",
        "CLIENT, SERVER, CLIENT, 4",
        "CLIENT, SERVER, SERVER, 6",
        "SERVER, SERVER, SERVER, 8",
        "SERVER, CLIENT, SERVER, 8",
        "SERVER, CLIENT, CLIENT, 4"
    })
    void whenStagesChooseStorage_thenRunMovesAndRedisIsOnlyAskedWhereItIsNeeded(
            String book, String pay, String check, int calls) {
        use(flow(1).stage("book", "storagePolicy", book)
                .stage("pay", "storagePolicy", pay)
                .stage("check", "storagePolicy", check)
                .stage("confirm"));
        for (String stage : new String[] {"book", "pay", "check", "confirm"}) {
            GuardedRequest request = send(stage);
            assertThat(request.blockedWith()).as(stage).isEmpty();
            if (!"book".equals(stage)) {
                assertThat(request.context().get("id", Long.class)).contains(5L);
            }
            request.context().put("id", 5);
            browser = World.succeed(request, browser);
        }

        assertThat(world.redis.calls).isEqualTo(calls);
        assertThat(browser).isEmpty();
        assertThat(send("confirm").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        world.waitFor(Duration.ofDays(2));
        send("confirm");
        assertThat(world.redis.entries.keySet()).noneMatch(key -> key.contains(":run:"));
    }

    @Test
    void whenRunIsInRedis_thenItsContentIsEncryptedAndEveryKeyExpires() {
        use(flow(1).stage("book", SERVER).stage("pay"));
        GuardedRequest booking = send("book");
        booking.context().put("email", "somebody@example.com");
        browser = World.succeed(booking, browser);

        assertThat(world.redis.entries).hasSize(2).allSatisfy((key, entry) -> {
            assertThat(key).startsWith("guardian:1::");
            assertThat(entry.fields().toString()).doesNotContain("example.com", "email");
            assertThat(entry.expiresAt()).isLessThanOrEqualTo(world.milliseconds() + 86_405_000);
        });
        assertThat(send("pay").context().get("email", String.class)).contains("somebody@example.com");
    }

    @Test
    void whenRequestIsHandled_thenSecondOneOfTheSameRunIsRejectedAtOnce() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm"));
        pass("book");
        Map<String, String> before = browser;

        GuardedRequest first = send("pay");

        assertThat(first.blockedWith()).isEmpty();
        assertThat(send("pay").blockedWith()).contains(Verdict.BUSY);
        browser = World.succeed(first, browser);
        pass("confirm");
        browser = before;
        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_OUTDATED);
    }

    @Test
    void whenLastStageStoresItsEnd_thenRunEndsOnceAndOnlyTheMarkerStays() {
        use(flow(1).stage("book")
                .stage("change", "ttlMs", "60000")
                .stage("pay", SERVER)
                .separateStage("cancel", SERVER)
                .connect(2, 4));
        pass("book");
        assertThat(send("pay").blockedWith()).contains(Verdict.VIOLATION);
        assertThat(world.redis.calls).as("for a refused request").isZero();
        pass("change");
        Map<String, String> old = browser;

        send("pay").complete(500, Map.of());
        assertThat(world.redis.entries).as("without a success").isEmpty();
        pass("pay");

        assertThat(browser).isEmpty();
        assertThat(world.redis.entries.keySet())
                .filteredOn(key -> !key.contains(":lock:"))
                .singleElement()
                .asString()
                .contains(":visit:");
        browser = old;
        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_OUTDATED);
        assertThat(send("cancel").blockedWith()).contains(Verdict.RUN_OUTDATED);
        world.waitFor(Duration.ofDays(2));
        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenLastStageStoresItsEndButIsNotEnforced_thenRedisNeverBlocksRequests(String mode) {
        use(flow(1).mode(mode).stage("book").stage("pay", SERVER));
        pass("book");
        Map<String, String> old = browser;
        world.redis.isDown = true;

        pass("pay");

        world.redis.isDown = false;
        world.waitFor(PausingScripts.PAUSE);
        browser = old;
        pass("pay");
    }

    @Test
    void whenOnlyLastStageStoresItsEnd_thenItStillNeedsRedis() {
        assertThat(new TestConfiguration(
                                flow(1).stage("book").stage("pay", SERVER).build())
                        .current()
                        .orElseThrow()
                        .flows())
                .flatExtracting(Flow::stagesWithServerSideStorage)
                .containsExactly("pay");
    }

    @Test
    void whenHandlerFails_thenLockEndsAndStageCanBeTriedAgain() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm", SERVER).stage("end"));
        pass("book");

        send("pay").complete(500, Map.of());
        send("pay").abandon();
        pass("pay");
        send("confirm").complete(400, Map.of());
        send("confirm").abandon();
        pass("confirm", "end");
    }

    @Test
    void whenRequestBreaksRule_thenLockEndsWithTheAnswer() {
        use(flow(1).stage("book", SERVER).stage("pay", SERVER).stage("confirm"));
        pass("book");

        assertThat(send("confirm").blockedWith()).contains(Verdict.VIOLATION);

        pass("pay", "confirm");
    }

    @Test
    void whenRequestStartsNewRunInstead_thenOldOneDoesNotStayLocked() {
        use(flow(1).stage("book", SERVER)
                .stage("pay", SERVER)
                .stage("confirm", SERVER)
                .connect(3, 1));
        pass("book", "pay");
        Map<String, String> old = browser;

        pass("book");

        browser = old;
        pass("confirm");
    }

    @Test
    void whenAnotherFlowBlocksTheRequest_thenNoRunStaysLocked() {
        use(
                flow(1).stage("book", SERVER).stage("pay", SERVER).stage("confirm"),
                flow(2).stage("choose").stage("wrap").stage("pay"));
        pass("book", "choose");

        assertThat(send("pay").blockedWith()).contains(Verdict.VIOLATION);

        pass("wrap", "pay", "confirm");
    }

    @Test
    void whenHandlerTakesLongerThanEverythingElse_thenItsStageIsStillSaved() {
        String minute = "60000";
        use(flow(1).stage("book", "ttlMs", minute, "storagePolicy", "SERVER")
                .stage("change", "ttlMs", minute)
                .stage("pay", "ttlMs", minute, "storagePolicy", "SERVER")
                .stage("confirm"));
        for (String stage : new String[] {"book", "change", "pay", "confirm"}) {
            GuardedRequest slow = send(stage);
            assertThat(slow.blockedWith()).as(stage).isEmpty();
            world.waitFor(Duration.ofMinutes(10));
            if ("pay".equals(stage) || "confirm".equals(stage)) {
                assertThat(send(stage).blockedWith()).isPresent();
            }
            browser = World.succeed(slow, browser);
        }
        assertThat(browser).isEmpty();
    }

    // Nothing would start the renewals again.
    @Test
    void whenRenewingLocksFailsUnexpectedly_thenTheyAreStillRenewedAfterwards() {
        use(flow(1).stage("book", SERVER).stage("pay", SERVER).stage("confirm"));
        pass("book");
        GuardedRequest slow = send("pay");
        world.redis.change = script -> {
            throw new IllegalStateException("This is a defect");
        };
        world.waitFor(LockRenewal.INTERVAL);
        world.redis.change = UnaryOperator.identity();

        world.waitFor(Duration.ofMinutes(5));

        browser = World.succeed(slow, browser);
        pass("confirm");
    }

    @Test
    void whenInstanceHangsAndLosesItsLock_thenOnlyTheOtherRequestCounts() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm"));
        pass("book");
        GuardedRequest hanging = send("pay");
        world.hangFor(Duration.ofSeconds(31));

        GuardedRequest second = send("pay");
        assertThat(second.blockedWith()).isEmpty();
        Map<String, String> after = World.succeed(second, browser);

        assertThat(hanging.complete(200, Map.of())).isEmpty();
        browser = after;
        pass("confirm");
    }

    @Test
    void whenAnswerToSavingIsLost_thenItIsTriedAgainAndCountsOnce() {
        use(flow(1).stage("book")
                .stage("pay", SERVER)
                .stage("check")
                .stage("confirm", SERVER)
                .stage("end"));
        for (String stage : new String[] {"book", "pay", "check", "confirm", "end"}) {
            GuardedRequest request = send(stage);
            world.redis.lostAnswers = 1;
            browser = World.succeed(request, browser);
            world.redis.lostAnswers = 0;
        }
        assertThat(browser).isEmpty();
    }

    @Test
    void whenAnswerToLockingIsLost_thenRequestIsBlockedAndNothingStaysLocked() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm"));
        pass("book");
        world.redis.lostAnswers = 1;

        assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);

        pass("pay", "confirm");
    }

    @Test
    void whenAnswersComeTooLateAgainAndAgain_thenRunIsNotLockedAfterThePause() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm"));
        pass("book");
        world.redis.lostAnswers = PausingScripts.FAILURES_BEFORE_PAUSE;
        for (int i = 0; i < PausingScripts.FAILURES_BEFORE_PAUSE; i++) {
            assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        }

        world.waitFor(PausingScripts.PAUSE);

        pass("pay", "confirm");
    }

    @Test
    void whenRedisFailsWhileTheHandlerRuns_thenRunStaysWhereItWas() {
        use(flow(1).stage("book").stage("pay", SERVER).stage("confirm"));
        pass("book");
        Map<String, String> before = browser;
        GuardedRequest payment = send("pay");

        world.redis.isDown = true;
        browser = World.succeed(payment, browser);
        world.redis.isDown = false;

        assertThat(browser).isEqualTo(before);
        world.waitFor(Duration.ofMinutes(1));
        assertThat(send("confirm").blockedWith()).contains(Verdict.VIOLATION);
        pass("pay", "confirm");
    }

    @Test
    void whenRedisIsDown_thenOnlyItsStagesAreBlockedAndSoonNobodyAsks() {
        use(
                flow(1).stage("book").stage("pay", SERVER).stage("confirm"),
                flow(2).stage("choose").stage("buy"));
        pass("book");
        world.redis.isDown = true;
        world.redis.calls = 0;

        for (int i = 0; i < 50; i++) {
            assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        }
        assertThat(world.redis.calls).isEqualTo(PausingScripts.FAILURES_BEFORE_PAUSE);
        pass("choose", "buy", "book");
        world.waitFor(PausingScripts.PAUSE);
        send("pay");
        send("pay");
        assertThat(world.redis.calls).isEqualTo(PausingScripts.FAILURES_BEFORE_PAUSE + 1);

        world.redis.isDown = false;
        world.waitFor(PausingScripts.PAUSE);
        pass("pay", "confirm");
    }

    @Test
    void whenConnectionIsBack_thenNobodyWaitsForTheEndOfThePause() {
        use(flow(1).stage("book").stage("pay", SERVER));
        pass("book");
        world.redis.isDown = true;
        world.redis.isConnected = false;
        for (int i = 0; i <= PausingScripts.FAILURES_BEFORE_PAUSE; i++) {
            assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        }

        world.redis.isDown = false;
        world.redis.isConnected = true;

        pass("pay");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenFlowIsNotEnforced_thenRedisNeverBlocksRequests(String mode) {
        use(flow(1).mode(mode).stage("book", SERVER).stage("pay", SERVER).stage("confirm"));
        world.redis.isDown = true;
        pass("book", "pay");
        world.redis.isDown = false;
        world.waitFor(PausingScripts.PAUSE);
        pass("book");

        GuardedRequest first = send("pay");
        assertThat(send("pay").blockedWith()).isEmpty();
        browser = World.succeed(first, browser);
        world.redis.isDown = true;
        pass("confirm");
    }

    @Test
    void whenRedisLosesItsData_thenRunsHaveToStartAgain() {
        use(flow(1).stage("book", SERVER).stage("change").stage("pay", SERVER).stage("confirm"));
        pass("book");
        world.redis.entries.clear();
        assertThat(send("change").blockedWith()).contains(Verdict.RUN_NOT_FOUND);

        pass("book", "change");
        world.redis.entries.clear();
        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        pass("book", "change", "pay", "confirm");
    }

    @Test
    void whenFirstStageIsRepeated_thenRepeatableOneContinuesAndOtherOnesStartAgain() {
        use(
                flow(1).stage("upload", "storagePolicy", "SERVER", "repeatMin", "2", "repeatMax", "2")
                        .connect(1, 1)
                        .stage("send"),
                flow(2).stage("book", SERVER).stage("pay"));

        pass("upload");
        assertThat(send("send").blockedWith()).contains(Verdict.VIOLATION);
        pass("upload", "send", "book", "book", "pay");
        assertThat(world.redis.entries.keySet())
                .filteredOn(key -> key.contains(":run:"))
                .hasSize(1);
    }

    @Test
    void whenRunIsRenewedAgainAndAgain_thenItStillEndsAfterThirtyDays() {
        use(flow(1).stage("book", SERVER)
                .stage("edit", "storagePolicy", "SERVER", "repeatMax", "null")
                .connect(2, 2)
                .stage("confirm"));
        pass("book");
        for (int day = 1; day <= 30; day++) {
            world.waitFor(Duration.ofHours(23).plusMinutes(59));
            pass("edit");
        }

        world.waitFor(Duration.ofHours(1));

        assertThat(send("edit").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    // The clock of the instance is wrong, so the times can only come from Redis.
    @ParameterizedTest
    @CsvSource({"59999, TOO_EARLY", "60000, ", "120000, ", "120001, TOO_LATE"})
    void whenRunIsInRedis_thenDelaysAreExactOnTheClockOfRedis(long milliseconds, Rule broken) {
        use(flow(1).stage("book", SERVER).stage("pay", LIMITED));
        pass("book");
        instance = world.newInstance(Duration.ofMinutes(3));

        world.waitFor(Duration.ofMillis(milliseconds));
        send("pay");

        assertThat(brokenRules()).isEqualTo(broken == null ? Map.of() : Map.of(1L, broken));
    }

    @Test
    void whenClockOfRedisGoesBack_thenStageWithoutEarliestTimeIsNotTooEarly() {
        use(flow(1).stage("book", SERVER).stage("pay", "delayMaxMs", "60000"));
        pass("book");

        world.hangFor(Duration.ofSeconds(-10));

        pass("pay");
    }

    @ParameterizedTest
    @CsvSource({"54999, TOO_EARLY", "55000, ", "125000, ", "125001, TOO_LATE"})
    void whenStageMovesRunToRedis_thenItsDelaysAreStillTolerated(long milliseconds, Rule broken) {
        use(flow(1).stage("book")
                .stage("pay", "delayMinMs", "60000", "delayMaxMs", "120000", "storagePolicy", "SERVER")
                .stage("confirm"));
        pass("book");

        world.waitFor(Duration.ofMillis(milliseconds));
        send("pay");

        assertThat(brokenRules()).isEqualTo(broken == null ? Map.of() : Map.of(1L, broken));
    }

    @ParameterizedTest
    @CsvSource({"56000, TOO_EARLY", "124000, TOO_LATE"})
    void whenRunsOfRequestAreInDifferentPlaces_thenEachHasItsOwnTolerance(long milliseconds, Rule broken) {
        use(
                flow(1).stage("book").stage("pay", LIMITED),
                flow(2).stage("book", SERVER).stage("pay", LIMITED),
                flow(3).stage("book").stage("pay", LIMITED));
        pass("book");

        world.waitFor(Duration.ofMillis(milliseconds));
        send("pay");

        assertThat(brokenRules()).isEqualTo(Map.of(2L, broken));
    }

    // Otherwise two requests with the same runs could each lock one of them and refuse the other request.
    @ParameterizedTest
    @ValueSource(strings = {"1,2,3", "3,2,1", "2,3,1"})
    void whenRequestHasSeveralFlows_thenTheirRunsAreLockedInFixedOrder(String order) {
        use(Stream.of(order.split(","))
                .map(id -> flow(Long.parseLong(id)).stage("book", SERVER).stage("pay"))
                .toArray(FlowBuilder[]::new));

        // Whoever asks Redis first does not get an answer.
        world.redis.lostAnswers = 1;
        send("book");
        assertThat(world.refused).extracting(result -> result.flow().id()).containsExactly(1L);
        world.refused.clear();
        world.redis.lostAnswers = 2;
        send("book");
        assertThat(world.refused).extracting(result -> result.flow().id()).containsExactly(1L, 2L);
    }

    private Map<Long, Rule> brokenRules() {
        return world.refused.stream()
                .collect(Collectors.toMap(
                        result -> result.flow().id(), result -> result.problem().rule()));
    }

    @Test
    void whenContextIsTooLargeForRedis_thenEnforcedFlowRefusesIt() {
        use(flow(1).stage("book", SERVER).stage("pay"));
        GuardedRequest booking = send("book");

        booking.context().put("text", "x".repeat(16_000));

        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> booking.context().put("text", "x".repeat(17_000)))
                .withMessageContaining("too large for server-side storage after stage \"book\"")
                .withMessageContaining("16384 is the maximum");
    }

    private void use(FlowBuilder... flows) {
        world = new World(flows);
        instance = world.newInstance();
    }

    private GuardedRequest send(String stage) {
        Optional<GuardedRequest> request = World.send(instance, browser, stage);
        return request.orElseThrow();
    }

    private void pass(String... stages) {
        for (String stage : stages) {
            GuardedRequest request = send(stage);
            assertThat(request.blockedWith()).as(stage).isEmpty();
            browser = World.succeed(request, browser);
        }
    }
}
