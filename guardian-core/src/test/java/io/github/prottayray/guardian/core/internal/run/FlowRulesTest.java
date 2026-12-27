package io.github.prottayray.guardian.core.internal.run;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class FlowRulesTest {

    @Test
    void whenStagesFollowTheConnectors_thenAllPassAndTheRunEnds() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay").stage("confirm"));

        walk.pass("book", "pay", "confirm");

        assertThat(walk.runs).isEmpty();
        assertThat(walk.post("confirm")).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenRequestBelongsToNoStage_thenNoFlowSaysAnything() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay"));

        assertThat(walk.post("other")).isEmpty();
        assertThat(walk.numberOfResults()).isZero();
    }

    @Test
    void whenStageBelongsToAnotherService_thenThisServiceIgnoresIt() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay", "serviceName", "payment-service"));

        assertThat(walk.post("pay")).isEmpty();
    }

    @Test
    void whenStageIsSkipped_thenRequestIsBlockedAndTheRunStays() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay").stage("confirm")).pass("book");

        assertThat(walk.post("confirm")).contains(Verdict.VIOLATION);
        assertThat(walk.problems()).containsExactly("it cannot follow stage \"book\"");
        walk.pass("pay", "confirm");
    }

    @Test
    void whenStageCannotRepeat_thenSecondRequestIsBlocked() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay").stage("confirm")).pass("book", "pay");

        assertThat(walk.post("pay")).contains(Verdict.VIOLATION);
    }

    @Test
    void whenHandlerFails_thenTheStageCanBeTriedAgain() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay").stage("confirm")).pass("book");

        assertThat(walk.post("pay", Map.of(), false)).isEmpty();
        assertThat(walk.post("confirm")).contains(Verdict.VIOLATION);
        walk.pass("pay", "confirm");
    }

    @Test
    void whenFlowHasBranches_thenEachOfThemLeadsToTheSameEnd() {
        // book leads to card or cash, and both lead to confirm.
        Walk walk = new Walk(flow(1).stage("book")
                .stage("card")
                .separateStage("cash")
                .connect(1, 3)
                .separateStage("confirm")
                .connect(2, 4)
                .connect(3, 4));

        walk.pass("book", "card", "confirm").pass("book", "cash", "confirm").pass("book", "card");
        assertThat(walk.post("cash")).contains(Verdict.VIOLATION);
    }

    @Test
    void whenFlowHasLoop_thenRepetitionsCountAgainInEachVisit() {
        Walk walk = new Walk(flow(1).stage("book")
                .stage("edit", "repeatMax", "2")
                .connect(2, 2)
                .stage("review")
                .connect(3, 2)
                .stage("confirm"));

        walk.pass("book", "edit", "edit");
        assertThat(walk.post("edit")).contains(Verdict.VIOLATION);
        assertThat(walk.problems()).containsExactly("it was already done 2 times, and 2 is the maximum");
        walk.pass("review", "edit", "edit", "review", "confirm");
    }

    @Test
    void whenStageIsLeftBeforeItsMinimum_thenNextStageIsBlocked() {
        Walk walk = new Walk(flow(1).stage("book")
                        .stage("upload", "repeatMin", "2", "repeatMax", "null")
                        .connect(2, 2)
                        .stage("confirm"))
                .pass("book", "upload");

        assertThat(walk.post("confirm")).contains(Verdict.VIOLATION);
        assertThat(walk.problems()).containsExactly("stage \"upload\" was only done 1 times, and 2 is the minimum");
        walk.pass("upload", "upload", "upload", "confirm");
    }

    @Test
    void whenFirstStageCanRepeat_thenItContinuesTheRunUntilTheMaximumAndThenStartsAgain() {
        Walk walk = new Walk(flow(1).stage("upload", "repeatMin", "2", "repeatMax", "2")
                .connect(1, 1)
                .stage("confirm"));

        walk.pass("upload");
        String first = walk.runs.get(1L).id();
        walk.pass("upload");
        assertThat(walk.runs.get(1L).id()).isEqualTo(first);
        walk.pass("upload");
        assertThat(walk.runs.get(1L).id()).isNotEqualTo(first);
    }

    @ParameterizedTest
    @CsvSource({"54, false", "56, true", "60, true", "124, true", "126, false"})
    void whenRunIsInCookie_thenDelaysAreToleratedFiveSeconds(long seconds, boolean allowed) {
        Walk walk = new Walk(flow(1).stage("book").stage("pay", "delayMinMs", "60000", "delayMaxMs", "120000"))
                .pass("book");

        walk.waitFor(Duration.ofSeconds(seconds));

        assertThat(walk.post("pay").isEmpty()).isEqualTo(allowed);
    }

    @Test
    void whenRunStartsInCookie_thenNobodyCanGuessItsId() throws RunLockException {
        Walk walk = new Walk(flow(1).stage("book").stage("pay"));

        RunIds.requireRandom(() -> walk.pass("book").runs.get(1L).id());
    }

    @ParameterizedTest
    @CsvSource({"64, true", "66, false"})
    void whenTimeToLiveIsOver_thenThereIsNoRunAnyMore(long seconds, boolean allowed) {
        Walk walk = new Walk(flow(1).stage("book", "ttlMs", "60000").stage("pay")).pass("book");

        walk.waitFor(Duration.ofSeconds(seconds));

        assertThat(walk.post("pay").isEmpty()).isEqualTo(allowed);
    }

    @Test
    void whenStagesRenewTheRun_thenItStillLeavesTheCookieAfterTheLongestWay() {
        Walk walk = new Walk(flow(1).stage("book", "ttlMs", "60000")
                .stage("pay", "ttlMs", "30000")
                .stage("confirm"));
        walk.pass("book");
        Run run = walk.runs.get(1L);

        assertThat(Duration.between(run.lastTransitionAt(), run.clientStayEndsAt()))
                .isEqualTo(Duration.ofSeconds(90));
        walk.pass("pay");
        assertThat(walk.runs.get(1L).clientStayEndsAt()).isEqualTo(run.clientStayEndsAt());
    }

    @Test
    void whenFlowHasLoop_thenRunStaysInTheCookieForOneDay() {
        Walk walk = new Walk(flow(1).stage("book", "ttlMs", "60000")
                .stage("edit", "ttlMs", "60000", "repeatMax", "null")
                .connect(2, 2)
                .stage("confirm"));
        walk.pass("book");

        for (int hours = 0; hours < 24 * 60; hours++) {
            walk.waitFor(Duration.ofMinutes(1));
            walk.pass("edit");
        }

        walk.waitFor(Duration.ofSeconds(10));
        assertThat(walk.post("edit")).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenNewVersionIsPublished_thenRunsKeepTheirVersion() {
        Walk walk = new Walk(flow(1).version(10, 10).stage("book").stage("pay")).pass("book");

        walk.publish(
                flow(1).version(10, 11).stage("book").stage("pay"),
                flow(1).version(11, 11).stage("book").stage("check").stage("pay"));

        walk.pass("pay", "book");
        assertThat(walk.post("pay")).contains(Verdict.VIOLATION);
        walk.pass("check", "pay");
    }

    @Test
    void whenRunIsFromVersionWithoutThisStage_thenRequestIsBlocked() {
        Walk walk = new Walk(flow(1).version(10, 10).stage("book").stage("pay")).pass("book");

        walk.publish(
                flow(1).version(10, 11).stage("book").stage("pay"),
                flow(1).version(11, 11).stage("book").stage("export").stage("pay"));

        assertThat(walk.post("export")).contains(Verdict.RUN_NOT_FOUND);
        assertThat(walk.problems())
                .containsExactly("its run is from version 10, in which this request is no later stage");
        walk.pass("pay");
        assertThat(walk.post("export")).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenRunIsFromVersionWithoutThisStage_thenNoOtherFlowStandsIn() {
        FlowBuilder tours = flow(2).version(20, 20).stage("tour").stage("pay");
        Walk walk = new Walk(flow(1).version(10, 10).stage("book").stage("check"), tours).pass("book", "tour");

        walk.publish(
                flow(1).version(10, 11).stage("book").stage("check"),
                flow(1).version(11, 11).sharingRequests().stage("book").stage("pay"),
                tours);

        assertThat(walk.post("pay")).contains(Verdict.RUN_NOT_FOUND);
        walk.pass("check", "pay");
    }

    @Test
    void whenVersionForNewRunsStopsSharing_thenItCountsAtOnce() {
        FlowBuilder tours = flow(2).version(20, 20).stage("tour").stage("pay");
        Walk walk =
                new Walk(flow(1).version(10, 10).sharingRequests().stage("book").stage("pay"), tours).pass("tour");

        walk.publish(
                flow(1).version(10, 11).sharingRequests().stage("book").stage("pay"),
                flow(1).version(11, 11).stage("book").stage("pay"),
                tours);

        assertThat(walk.post("pay")).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenFirstStageOfOldVersionIsLaterStageNow_thenRunOfOldVersionDoesNotOpenIt() {
        Walk walk = new Walk(flow(1).version(10, 10).stage("book").stage("pay")).pass("book");

        walk.publish(
                flow(1).version(10, 11).stage("book").stage("pay"),
                flow(1).version(11, 11).stage("choose").stage("book").stage("pay"));

        assertThat(walk.post("book")).contains(Verdict.RUN_NOT_FOUND);
    }

    @Test
    void whenNewVersionHasNoSuchStage_thenRequestPassesWithAndWithoutRun() {
        Walk walk =
                new Walk(flow(1).version(10, 10).stage("book").stage("check").stage("pay"));
        FlowBuilder[] published = {
            flow(1).version(10, 11).stage("book").stage("check").stage("pay"),
            flow(1).version(11, 11).stage("choose").stage("pay")
        };
        walk.publish(published);
        walk.pass("check", "book");

        walk.publish(flow(1).version(10, 10).stage("book").stage("check").stage("pay"));
        walk.pass("book");
        walk.publish(published);
        walk.pass("book");
    }

    @Test
    void whenVersionOfTheRunIsUnknown_thenOnlyItsStagesAreUnavailable() {
        Walk walk = new Walk(flow(1).version(10, 10).stage("book").stage("pay")).pass("book");

        walk.publish(flow(1).version(11, 11).stage("book").stage("pay"));

        assertThat(walk.post("pay")).contains(Verdict.UNAVAILABLE);
        walk.pass("other", "book", "pay");
    }

    @ParameterizedTest
    @EnumSource(EnforcementMode.class)
    void whenFirstVersionWaits_thenNothingIsChecked(EnforcementMode mode) {
        Walk walk =
                new Walk(flow(1).mode(mode.name()).notStarted().stage("book").stage("pay"));

        walk.pass("pay", "book");
        assertThat(walk.numberOfResults()).isZero();
        assertThat(walk.runs).isEmpty();
    }

    @Test
    void whenFlowIsSwitchedOff_thenItIsIgnoredAtOnceAlsoForRuns() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay").stage("confirm")).pass("book");
        assertThat(walk.post("confirm")).isPresent();

        walk.publish(flow(1).switchedOff().stage("book").stage("pay").stage("confirm"));

        walk.pass("confirm");
        assertThat(walk.numberOfResults()).isZero();
    }

    @Test
    void whenTwoStagesHaveTheSameMatcher_thenTheOneThatCanFollowCounts() {
        String matcher = "request.path == '/step'";
        Walk walk = new Walk(flow(1).stage("one", "requestMatcher", matcher)
                .stage("two", "requestMatcher", matcher)
                .stage("three", "requestMatcher", matcher));

        walk.pass("step", "step");
        assertThat(walk.runs.get(1L).stageKey()).isEqualTo("2");
        walk.pass("step");
        assertThat(walk.runs).isEmpty();
    }

    @Test
    void whenBranchesDifferOnlyInTheirRequestCheck_thenThePassingOneCounts() {
        String matcher = "request.path == '/pay'";
        Walk walk = new Walk(flow(1).stage("book")
                        .stage("card", "requestMatcher", matcher, "requestValidator", "request.body.type == 'card'")
                        .separateStage(
                                "cash", "requestMatcher", matcher, "requestValidator", "request.body.type == 'cash'")
                        .connect(1, 3)
                        .separateStage("end")
                        .connect(2, 4)
                        .connect(3, 4))
                .pass("book");

        assertThat(walk.post("pay", Map.of("type", "cash"), true)).isEmpty();
        assertThat(walk.runs.get(1L).stageKey()).isEqualTo("3");
    }

    @Test
    void whenRequestCheckFails_thenRequestIsBlocked() {
        Walk walk = new Walk(flow(1).stage("book").stage("pay", "requestValidator", "request.body.amount > 5"))
                .pass("book");

        assertThat(walk.post("pay", Map.of("amount", 5L), true)).contains(Verdict.VIOLATION);
        assertThat(walk.post("pay", Map.of(), true)).contains(Verdict.VIOLATION);
        assertThat(walk.problems())
                .containsExactly("its request check failed. The expression failed with ATTRIBUTE_NOT_FOUND in"
                        + " request.body.amount > 5");
        assertThat(walk.post("pay", Map.of("amount", 6L), true)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"ENFORCE, true, 1", "MONITOR, false, 1", "CONTEXT_ONLY, false, 0"})
    void whenMatcherFails_thenOnlyEnforcedFlowBlocks(String mode, boolean blocked, int problems) {
        Walk walk = new Walk(flow(1).mode(mode)
                .stage("book", "requestMatcher", "request.body.id == 1")
                .stage("pay"));

        assertThat(walk.post("anything").isPresent()).isEqualTo(blocked);
        assertThat(walk.problems()).hasSize(problems);
    }

    @Test
    void whenFlowIsMonitored_thenRunFollowsWhatHappenedAndEachViolationIsReportedOnce() {
        Walk walk = new Walk(flow(1).mode("MONITOR")
                .stage("book")
                .stage("pay")
                .stage("check")
                .stage("confirm"));

        walk.pass("book", "check");
        assertThat(walk.problems()).containsExactly("it cannot follow stage \"book\"");
        assertThat(walk.runs.get(1L).deviated()).isTrue();

        walk.pass("confirm");
        assertThat(walk.problems()).isEmpty();
    }

    @Test
    void whenMonitoredFlowHasNoRun_thenThisIsOnlyReported() {
        Walk walk = new Walk(flow(1).mode("MONITOR").stage("book").stage("pay"));

        walk.pass("pay");

        assertThat(walk.problems()).containsExactly("no run");
        assertThat(walk.runs).isEmpty();
    }

    @Test
    void whenFlowOnlyCarriesContext_thenNothingIsChecked() {
        Walk walk = new Walk(flow(1).mode("CONTEXT_ONLY")
                .stage("book")
                .stage("pay", "requestValidator", "false", "delayMinMs", "60000")
                .stage("confirm"));

        walk.pass("pay", "book", "confirm", "book", "pay");

        assertThat(walk.problems()).isEmpty();
        assertThat(walk.runs.get(1L).stageKey()).isEqualTo("2");
    }

    @Test
    void whenModeChangesDuringRun_thenItAppliesAtOnce() {
        Walk walk = new Walk(flow(1).mode("MONITOR").stage("book").stage("pay").stage("confirm")).pass("book");

        walk.publish(flow(1).stage("book").stage("pay").stage("confirm"));

        assertThat(walk.post("confirm")).contains(Verdict.VIOLATION);
    }

    @Test
    void whenTwoEnforcedFlowsHaveRuns_thenBothMustAllowTheRequest() {
        Walk walk = new Walk(
                flow(1).stage("book").stage("pay"),
                flow(2).stage("choose").stage("wrap").stage("pay"));

        walk.pass("book", "choose");
        assertThat(walk.post("pay")).contains(Verdict.VIOLATION);
        assertThat(walk.runs.keySet()).isEqualTo(Set.of(1L, 2L));
        walk.pass("wrap", "pay");
        assertThat(walk.runs).isEmpty();
    }

    @Test
    void whenMonitoredFlowDeviates_thenEnforcedFlowStillDecides() {
        Walk walk = new Walk(
                flow(1).stage("book").stage("pay"),
                flow(2).mode("MONITOR").stage("choose").stage("wrap").stage("pay"));

        walk.pass("book", "choose", "pay");

        assertThat(walk.problems()).containsExactly("it cannot follow stage \"choose\"");
    }
}
