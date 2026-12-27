package io.github.prottayray.guardian.core.internal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * What {@link RunStore} and {@link RunLock} promise. The tests of a store extend this class and say how to reach it. The
 * tests of the rules rely on all of it.
 */
@Timeout(60)
public abstract class RunStoreContract {

    private static final long FLOW = 1;
    private static final UUID VERSION = SampleFlow.id(10);
    private static final KeyScope SCOPE = new KeyScope(1, null);
    private static final Duration HOUR = Duration.ofHours(1);
    /** Longer than any lock without its instance. */
    private static final Duration LOCK_IS_OVER = Duration.ofMinutes(1);

    private static final IndexChange NO_INDEX = new IndexChange(VERSION, Set.of(), Set.of());
    private static final RunStore.Permission EVERYBODY = run -> null;
    private static final RunStore.Permission NOBODY = run -> new Problem(Rule.OWNER, "belongs to somebody else");

    private Surroundings world;
    private RunStore store;
    private RunStore otherInstance;

    /** Creates an empty store that no other test uses. */
    protected abstract Surroundings newSurroundings();

    @BeforeEach
    void connect() {
        world = newSurroundings();
        store = world.newInstance(SCOPE);
        otherInstance = world.newInstance(SCOPE);
    }

    @Test
    void whenRunIsSaved_thenEveryInstanceReadsItAsItWas() throws RunLockException {
        RunLock lock = store.start(FLOW);
        assertThat(lock.run()).isNull();
        Run saved = onServer(lock.runId(), 1, HOUR);
        lock.save(saved, false, NO_INDEX);

        RunLock again = open(otherInstance, saved);

        assertThat(again.run()).isEqualTo(saved);
        assertThat(again.runId()).isEqualTo(saved.id());
    }

    @Test
    void whenRunStartsInStore_thenNobodyCanGuessItsId() throws RunLockException {
        RunIds.requireRandom(() -> {
            RunLock lock = store.start(FLOW);
            lock.release();
            return lock.runId();
        });
    }

    @Test
    void whenRequestIsReleased_thenRunIsAsBefore() throws RunLockException {
        RunLock started = store.start(FLOW);
        started.release();
        assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(store, onServer(started.runId(), 1, HOUR)));
        Run saved = startAndSave(HOUR);

        open(store, saved).release();

        assertThat(open(otherInstance, saved).run()).isEqualTo(saved);
    }

    @Test
    void whenLockIsReleasedAfterSaving_thenTheNextRequestKeepsItsLock() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock first = open(store, saved);
        first.save(saved, false, NO_INDEX);
        open(otherInstance, saved);

        first.release();

        assertVerdict(Verdict.BUSY, () -> open(store, saved));
    }

    @Test
    void whenManyRequestsWantTheSameRun_thenOneGetsItAndTheOthersAreBusy() throws Exception {
        Run saved = startAndSave(HOUR);

        List<Verdict> verdicts = atTheSameTime(() -> open(world.newInstance(SCOPE), saved));

        assertThat(verdicts).filteredOn(Verdict.ALLOWED::equals).hasSize(1);
        assertThat(verdicts).filteredOn(Verdict.BUSY::equals).hasSize(verdicts.size() - 1);
    }

    @Test
    void whenManyRequestsBringTheSameRun_thenOneGetsItAndTheOthersAreBusy() throws Exception {
        Run sent = withClient(Run.newId(), 0, HOUR);

        List<Verdict> verdicts = atTheSameTime(() -> world.newInstance(SCOPE).enter(FLOW, sent));

        assertThat(verdicts).filteredOn(Verdict.ALLOWED::equals).hasSize(1);
        assertThat(verdicts).filteredOn(Verdict.BUSY::equals).hasSize(verdicts.size() - 1);
    }

    @Test
    void whenHandlerTakesLongerThanTheRunLasts_thenItStillHasTheRun() throws RunLockException {
        Run saved = startAndSave(Duration.ofMinutes(1));
        RunLock slow = open(store, saved);

        world.waitFor(Duration.ofMinutes(10));

        assertVerdict(Verdict.BUSY, () -> open(otherInstance, saved));
        assertThat(slow.now()).isEqualTo(world.now());
        Run next = onServer(saved.id(), 1, HOUR);
        slow.save(next, false, NO_INDEX);
        assertThat(open(otherInstance, next).run()).isEqualTo(next);
    }

    @Test
    void whenHandlerTakesLongerThanTheStayWithTheClient_thenOlderStatesStayWorthless() throws RunLockException {
        Run sent = withClient(Run.newId(), 0, Duration.ofMinutes(2));
        Run entered = enterAndSave(sent, Duration.ofMinutes(2));
        RunLock slow = open(store, entered);

        world.waitFor(Duration.ofMinutes(10));

        Run back = withClient(sent.id(), 1, HOUR);
        slow.save(back, true, NO_INDEX);
        assertVerdict(Verdict.RUN_OUTDATED, () -> otherInstance.enter(FLOW, sent));
        otherInstance.enter(FLOW, back).release();
    }

    @Test
    void whenInstanceHangs_thenAnotherRequestGetsTheRunAndOnlyThatOneCounts() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock hanging = open(store, saved);

        world.hangFor(LOCK_IS_OVER);

        RunLock second = open(otherInstance, saved);
        assertVerdict(Verdict.UNAVAILABLE, () -> hanging.save(null, false, NO_INDEX));
        Run next = onServer(saved.id(), 1, HOUR);
        second.save(next, false, NO_INDEX);
        assertVerdict(Verdict.UNAVAILABLE, () -> hanging.save(null, false, NO_INDEX));
        assertThat(open(store, next).run()).isEqualTo(next);
    }

    @Test
    void whenAnswerToSavingIsLost_thenRunMovesOnOnce() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock lock = open(store, saved);
        Run next = onServer(saved.id(), 1, HOUR);
        world.loseNextAnswer();

        lock.save(next, false, NO_INDEX);

        assertThat(open(otherInstance, next).run()).isEqualTo(next);
    }

    @Test
    void whenAnswerToLockingIsLost_thenNothingStaysLocked() throws RunLockException {
        Run saved = startAndSave(HOUR);
        world.loseNextAnswer();

        assertVerdict(Verdict.UNAVAILABLE, () -> open(store, saved));

        assertThat(open(otherInstance, saved).run()).isEqualTo(saved);
    }

    @Test
    void whenRunEnds_thenItIsGone() throws RunLockException {
        Run saved = startAndSave(HOUR);

        open(store, saved).save(null, false, NO_INDEX);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(store, saved));
    }

    @Test
    void whenRunExpires_thenItIsGoneAfterTheTolerance() throws RunLockException {
        Run saved = startAndSave(HOUR);

        world.waitFor(HOUR.plus(Run.CLOCK_TOLERANCE).minusSeconds(1));
        open(store, saved).release();
        // Locking it did not make it last longer than the lock.
        world.waitFor(LOCK_IS_OVER);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(store, saved));
    }

    @Test
    void whenRunMovesBetweenClientAndStore_thenOnlyItsNewestStateCanEnter() throws RunLockException {
        Run first = withClient(Run.newId(), 0, HOUR);
        Run entered = enterAndSave(first, HOUR);
        assertVerdict(Verdict.RUN_OUTDATED, () -> store.enter(FLOW, first));

        Run back = withClient(first.id(), 1, HOUR);
        open(store, entered).save(back, true, NO_INDEX);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(store, entered));
        assertVerdict(Verdict.RUN_OUTDATED, () -> otherInstance.enter(FLOW, first));
        assertThat(otherInstance.enter(FLOW, back).run()).isNull();
    }

    @Test
    void whenRunHasEnded_thenOlderStatesNeverEnterAgain() throws RunLockException {
        Run first = withClient(Run.newId(), 0, HOUR);
        Run entered = enterAndSave(first, Duration.ofMinutes(1));

        open(store, entered).save(null, true, NO_INDEX);

        for (int minutes = 0; minutes < 70; minutes += 5) {
            // Afterwards the store remembers nothing, because no client can use this state any more.
            Verdict expected = minutes <= HOUR.toMinutes() ? Verdict.RUN_OUTDATED : Verdict.RUN_NOT_FOUND;
            assertVerdict(expected, () -> store.enter(FLOW, first));
            world.waitFor(Duration.ofMinutes(5));
        }
    }

    @Test
    void whenRunOfTheClientEndsInTheStore_thenNoStateOfItEntersAgain() throws RunLockException {
        Run first = withClient(Run.newId(), 0, HOUR);
        RunLock lock = store.enter(FLOW, first);
        assertVerdict(Verdict.BUSY, () -> otherInstance.enter(FLOW, first));

        lock.save(null, true, NO_INDEX);

        for (int minutes = 0; minutes < 70; minutes += 5) {
            Verdict expected = minutes <= HOUR.toMinutes() ? Verdict.RUN_OUTDATED : Verdict.RUN_NOT_FOUND;
            assertVerdict(expected, () -> otherInstance.enter(FLOW, first));
            world.waitFor(Duration.ofMinutes(5));
        }
    }

    @Test
    void whenStoreDoesNotKnowTheRun_thenNewerStateIsMissingAndNotOutdated() {
        Run back = withClient(Run.newId(), 1, HOUR);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> store.enter(FLOW, back));
    }

    @Test
    void whenRequestThatBringsRunIsReleased_thenSameStateCanEnterAgain() throws RunLockException {
        Run sent = withClient(Run.newId(), 0, HOUR);

        store.enter(FLOW, sent).release();

        otherInstance.enter(FLOW, sent).release();
    }

    @Test
    void whenStayWithTheClientIsOver_thenRunCannotEnter() {
        Run sent = withClient(Run.newId(), 0, HOUR);

        world.waitFor(HOUR.plus(Run.CLOCK_TOLERANCE));

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> store.enter(FLOW, sent));
    }

    @Test
    void whenRequestMustNotHaveTheRun_thenItLooksLikeNoRunAlsoWhileItIsLocked() throws RunLockException {
        Run saved = startAndSave(HOUR);
        assertVerdict(Verdict.RUN_NOT_FOUND, () -> store.open(FLOW, referenceTo(saved), NOBODY));

        RunLock lock = open(store, saved);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> otherInstance.open(FLOW, referenceTo(saved), NOBODY));
        assertVerdict(Verdict.BUSY, () -> otherInstance.open(FLOW, referenceTo(saved), EVERYBODY));
        lock.release();
    }

    @Test
    void whenRunHasValues_thenOnlyTheCurrentOnesFindIt() throws RunLockException {
        Set<ValueGroup> payment = Set.of(new ValueGroup("payment", List.of("p-1", 5L)));
        Set<ValueGroup> refund = Set.of(new ValueGroup("refund", List.of("r-1")));
        RunLock lock = store.start(FLOW);
        Run saved = onServer(lock.runId(), 1, HOUR);
        lock.save(saved, false, new IndexChange(VERSION, Set.of(), payment));
        assertThat(find(VERSION, payment)).containsExactly(referenceTo(saved));

        RunLock second = open(store, saved);
        assertThat(find(VERSION, payment)).as("while it is locked").containsExactly(referenceTo(saved));
        second.save(saved, false, new IndexChange(VERSION, payment, refund));

        assertThat(find(VERSION, payment)).isEmpty();
        assertThat(find(VERSION, refund)).containsExactly(referenceTo(saved));
        open(store, saved).save(null, false, new IndexChange(VERSION, refund, Set.of()));
        assertThat(find(VERSION, refund)).isEmpty();
    }

    @Test
    void whenValueIsNotTheSame_thenItFindsNothing() throws RunLockException {
        saveWith(new ValueGroup("payment", List.of(5L)), HOUR);

        assertThat(find(VERSION, Set.of(new ValueGroup("payment", List.of("5")))))
                .isEmpty();
        assertThat(find(VERSION, Set.of(new ValueGroup("refund", List.of(5L))))).isEmpty();
        assertThat(find(VERSION, Set.of(new ValueGroup("payment", List.of(5L, 5L)))))
                .isEmpty();
        assertThat(find(SampleFlow.id(11), Set.of(new ValueGroup("payment", List.of(5L)))))
                .isEmpty();
    }

    @Test
    void whenSeveralRunsHaveTheValue_thenMoreThanOneIsFoundUntilTheyExpire() throws RunLockException {
        ValueGroup payment = new ValueGroup("payment", List.of("p-1"));
        saveWith(payment, Duration.ofMinutes(1));
        saveWith(payment, Duration.ofMinutes(1));
        Run longest = saveWith(payment, HOUR);

        assertThat(find(VERSION, Set.of(payment))).hasSizeGreaterThan(1);

        world.waitFor(Duration.ofMinutes(2));
        assertThat(find(VERSION, Set.of(payment))).containsExactly(referenceTo(longest));
    }

    @Test
    void whenStoreIsDown_thenEverythingFailsAndTheRunIsThereAfterwards() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock lock = open(store, saved);
        world.setDown(true);

        assertVerdict(Verdict.UNAVAILABLE, () -> store.start(FLOW));
        assertVerdict(Verdict.UNAVAILABLE, () -> open(store, saved));
        assertVerdict(Verdict.UNAVAILABLE, () -> store.enter(FLOW, withClient(Run.newId(), 0, HOUR)));
        assertVerdict(Verdict.UNAVAILABLE, () -> find(VERSION, Set.of(new ValueGroup("payment", List.of("p-1")))));
        lock.release();

        world.setDown(false);
        world.hangFor(LOCK_IS_OVER);
        assertThat(open(store, saved).run()).isEqualTo(saved);
    }

    @Test
    void whenStoreFailedOften_thenFinishedWorkIsStillSaved() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock lock = open(store, saved);
        world.setDown(true);
        for (int i = 0; i < 20; i++) {
            assertVerdict(Verdict.UNAVAILABLE, () -> store.start(FLOW));
        }
        world.setDown(false);
        Run next = onServer(saved.id(), 1, HOUR);

        lock.save(next, false, NO_INDEX);

        assertThat(open(otherInstance, next).run()).isEqualTo(next);
    }

    @Test
    void whenStoreLosesItsData_thenRunsAreGoneAndNothingCanBeSaved() throws RunLockException {
        Run saved = startAndSave(HOUR);
        RunLock lock = open(store, saved);

        world.loseData();

        assertVerdict(Verdict.UNAVAILABLE, () -> lock.save(saved, false, NO_INDEX));
        assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(otherInstance, saved));
    }

    @Test
    void whenScopeOrFlowDiffers_thenThereIsNoRun() throws RunLockException {
        ValueGroup payment = new ValueGroup("payment", List.of("p-1"));
        Run saved = saveWith(payment, HOUR);

        assertVerdict(Verdict.RUN_NOT_FOUND, () -> store.open(FLOW + 1, referenceTo(saved), EVERYBODY));
        for (KeyScope scope : List.of(new KeyScope(2, null), new KeyScope(1, "team-a"))) {
            RunStore other = world.newInstance(scope);
            assertVerdict(Verdict.RUN_NOT_FOUND, () -> open(other, saved));
            assertThat(other.find(Map.of(VERSION, Set.of(payment)))).isEmpty();
        }
    }

    @Test
    void whenRunIsKept_thenNobodyCanReadItAndNothingStaysForever() throws RunLockException {
        saveWith(new ValueGroup("payment", List.of("secret-payment")), HOUR);
        enterAndSave(withClient(Run.newId(), 0, HOUR), HOUR);

        assertThat(world.content()).isNotEmpty().doesNotContain("secret-payment", "somebody@example.com", "email");

        world.waitFor(HOUR.plus(LOCK_IS_OVER));
        assertThat(world.content()).isEmpty();
    }

    private Run startAndSave(Duration timeToLive) throws RunLockException {
        RunLock lock = store.start(FLOW);
        Run run = onServer(lock.runId(), 1, timeToLive);
        lock.save(run, false, NO_INDEX);
        return run;
    }

    private Run saveWith(ValueGroup group, Duration timeToLive) throws RunLockException {
        RunLock lock = store.start(FLOW);
        Run run = onServer(lock.runId(), 1, timeToLive);
        lock.save(run, false, new IndexChange(VERSION, Set.of(), Set.of(group)));
        return run;
    }

    private Run enterAndSave(Run sent, Duration timeToLive) throws RunLockException {
        Run run = onServer(sent.id(), sent.visit() + 1, timeToLive);
        store.enter(FLOW, sent).save(run, true, NO_INDEX);
        return run;
    }

    private static RunLock open(RunStore instance, Run run) throws RunLockException {
        return instance.open(FLOW, referenceTo(run), EVERYBODY);
    }

    private List<RunReference> find(UUID version, Set<ValueGroup> groups) throws RunLockException {
        return otherInstance.find(Map.of(version, groups));
    }

    private static RunReference referenceTo(Run run) {
        return new RunReference(run.id(), run.flowVersionId());
    }

    private Run onServer(String id, long visit, Duration timeToLive) {
        return newRun(id, visit, timeToLive, null);
    }

    private Run withClient(String id, long visit, Duration timeToLive) {
        return newRun(id, visit, timeToLive, world.now().plus(timeToLive));
    }

    private Run newRun(String id, long visit, Duration timeToLive, Instant clientStayEndsAt) {
        Instant now = world.now();
        Map<String, Object> context = Map.of("email", "somebody@example.com");
        Instant end = now.plus(timeToLive);
        return new Run(id, VERSION, "3", 1, visit, false, now, now, end, clientStayEndsAt, null, context);
    }

    private static List<Verdict> atTheSameTime(Callable<RunLock> request) throws Exception {
        ExecutorService requests = Executors.newFixedThreadPool(8);
        try {
            List<Verdict> verdicts = new ArrayList<>();
            for (Future<Verdict> verdict : requests.invokeAll(Collections.nCopies(40, verdictOf(request)))) {
                verdicts.add(verdict.get());
            }
            return verdicts;
        } finally {
            requests.shutdownNow();
        }
    }

    private static Callable<Verdict> verdictOf(Callable<RunLock> request) {
        return () -> {
            try {
                request.call();
                return Verdict.ALLOWED;
            } catch (RunLockException exception) {
                return exception.verdict();
            }
        };
    }

    private static void assertVerdict(Verdict verdict, ThrowingCallable call) {
        RunLockException exception = catchThrowableOfType(RunLockException.class, call);
        assertThat(exception).as("the failure of the store").isNotNull();
        assertThat(exception.verdict()).isEqualTo(verdict);
    }

    /** A store, its time, and what can go wrong with it. */
    protected interface Surroundings {

        /** What another instance of an application would use. */
        RunStore newInstance(KeyScope scope);

        /** The time of the store. */
        Instant now();

        /** Lets time pass while the instances work and keep their locks. */
        void waitFor(Duration duration);

        /** Lets time pass while the instances hang. */
        void hangFor(Duration duration);

        void setDown(boolean isDown);

        /** The store does what the next request says, but its answer never arrives. */
        void loseNextAnswer();

        void loseData();

        /** Everything in the store that has not expired, as text. Empty when there is nothing. */
        String content();
    }
}
