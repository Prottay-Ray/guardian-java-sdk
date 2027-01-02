package io.github.prottayray.guardian.core.internal.request;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

class FlowGuardTest {

    private final Map<String, String> browser = new HashMap<>();
    private final LimitedLog log = new LimitedLog();
    private final KeyRing keyRing = TestKeys.ring("k1");
    private TestConfiguration configuration;
    private GuardedRequest last;

    @Test
    void whenValueIsStored_thenItIsThereInLaterStagesWithItsType() {
        use(flow(1).stage("book").stage("pay").stage("confirm"));
        RequestContext booking = send("book").context();
        booking.put("id", 42);
        booking.put("price", new BigDecimal("19.90"));
        booking.put("items", List.of(Map.of("name", "tour")));
        assertThat(booking.get("id", Long.class)).contains(42L);
        succeed();

        RequestContext payment = send("pay").context();

        assertThat(payment.get("id", Integer.class)).contains(42);
        assertThat(payment.get("id", long.class)).contains(42L);
        assertThat(payment.get("price", BigDecimal.class)).contains(new BigDecimal("19.9"));
        assertThat(payment.get("items", List.class)).contains(List.of(Map.of("name", "tour")));
        assertThat(payment.get("missing", String.class)).isEmpty();
    }

    @Test
    void whenStageHasContextKeys_thenOnlyTheirValuesAreKept() {
        use(flow(1).stage("book", "contextKeys", "[\"id\"]").stage("pay"));
        RequestContext booking = send("book").context();
        booking.put("id", "b1");
        booking.put("secret", "x".repeat(10_000));
        succeed();

        RequestContext payment = send("pay").context();

        assertThat(payment.get("id", String.class)).contains("b1");
        assertThat(payment.get("secret", String.class)).isEmpty();
    }

    @Test
    void whenVersionCarriesNoContext_thenItIsAlwaysEmpty() {
        use(flow(1).withoutContext().stage("book").stage("pay"));
        send("book").context().put("id", "b1");
        succeed();

        assertThat(send("pay").context().get("id", String.class)).isEmpty();
    }

    @Test
    void whenRequestCheckUsesContext_thenItSeesWhatWasStored() {
        use(flow(1).stage("book").stage("pay", "requestValidator", "request.body.id == context.id"));
        send("book").context().put("id", 42);
        succeed();

        assertThat(send("pay", Map.of("id", 43L)).blockedWith()).contains(Verdict.VIOLATION);
        assertThat(send("pay", Map.of("id", 42L)).blockedWith()).isEmpty();
    }

    @Test
    void whenContextDoesNotFit_thenEnforcedFlowRefusesItAndSaysWhatToDo() {
        use(flow(1).stage("book").stage("pay"));
        RequestContext context = send("book").context();
        context.put("id", "b1");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> context.put("text", "private".repeat(600)))
                .withMessageContaining("stage \"book\" of flow \"Flow 1\" (ID 1)")
                .withMessageContaining("id=4")
                .withMessageContaining("text=4202")
                .withMessageContaining("store an ID instead")
                .withMessageNotContaining("private");
        assertThat(context.get("text", String.class)).isEmpty();
        assertThat(context.get("id", String.class)).contains("b1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenFlowIsNotEnforced_thenContextNeverThrows(String mode) {
        use(flow(1).mode(mode).stage("book").stage("pay"));
        RequestContext context = send("book").context();

        context.put("text", "x".repeat(5_000));
        context.put("id", UUID.randomUUID());
        context.put("nothing", null);
        context.put("number", 5);

        assertThat(context.get("text", String.class)).isEmpty();
        assertThat(context.get("number", String.class)).isEmpty();
        succeed();
        context.put("late", 1);
        assertThat(send("pay").context().get("number", Long.class)).contains(5L);
    }

    static List<Object> valuesThatCannotBeStored() {
        return List.of(
                UUID.randomUUID(),
                Double.NaN,
                new BigDecimal("0.12345678901234567890"),
                Map.of(1, "x"),
                List.of(new Object()));
    }

    @ParameterizedTest
    @MethodSource("valuesThatCannotBeStored")
    void whenValueIsNotAllowed_thenPutFailsAtOnce(Object value) {
        use(flow(1).stage("book").stage("pay"));
        RequestContext context = send("book").context();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> context.put("key", value))
                .withMessageStartingWith("The value for \"key\" cannot be stored in a flow.");
    }

    @Test
    void whenValuesAreNestedTooDeeply_thenPutFailsAtOnce() {
        use(flow(1).stage("book").stage("pay"));
        RequestContext context = send("book").context();
        List<Object> itself = new ArrayList<>();
        itself.add(itself);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> context.put("key", itself))
                .withMessageContaining("more than 20 lists or maps inside each other");
    }

    @Test
    void whenValueDoesNotHaveTheWantedType_thenOnlyEnforcedFlowFailsAndNobodySeesIt() {
        use(flow(1).stage("book").stage("pay"));
        RequestContext context = send("book").context();
        context.put("text", "private");
        context.put("large", 1L << 40);
        context.put("half", 0.5);

        assertThat(context.get("large", BigInteger.class)).contains(BigInteger.ONE.shiftLeft(40));
        assertThat(context.get("half", double.class)).contains(0.5);
        for (String key : List.of("text", "large", "half")) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> context.get(key, Integer.class))
                    .withMessageStartingWith("The value for \"" + key + "\" is a ")
                    .withMessageNotContaining("private");
        }

        use(flow(1).mode("MONITOR").stage("book").stage("pay"));
        RequestContext monitored = send("book").context();
        monitored.put("text", "private");
        assertThat(monitored.get("text", Integer.class)).isEmpty();
    }

    @Test
    void whenFlowsHaveDifferentValues_thenEachRunHasItsOwn() {
        use(flow(1).stage("book").stage("pay"), flow(2).stage("choose").stage("pay"));
        send("book").context().put("id", "b1");
        succeed();
        send("choose").context().put("id", "c1");
        succeed();

        RequestContext context = send("pay").context();

        assertThatIllegalStateException().isThrownBy(() -> context.get("id", String.class));
        assertThat(context.runs())
                .extracting(run -> run.get("id", String.class).orElse(null))
                .containsExactly("b1", "c1");
        context.put("id", "same");
        assertThat(context.get("id", String.class)).contains("same");
    }

    @Test
    void whenOnlyFlowsThatAreNotEnforcedDisagree_thenNothingFails() {
        use(
                flow(1).stage("book").stage("pay"),
                flow(2).mode("MONITOR").stage("choose").stage("pay"),
                flow(3).mode("MONITOR").stage("select").stage("pay"));
        for (String stage : List.of("book", "choose", "select")) {
            RequestContext context = send(stage).context();
            context.put("book".equals(stage) ? "id" : "other", stage);
            context.put("choose".equals(stage) ? "id" : "unused", stage);
            succeed();
        }

        RequestContext context = send("pay").context();

        assertThat(context.get("id", String.class)).contains("book");
        assertThat(context.get("other", String.class)).isEmpty();
    }

    @Test
    void whenResponseIsAnError_thenRunStaysWhereItWas() {
        use(flow(1).stage("book").stage("pay").stage("confirm"));
        send("book");
        succeed();
        Map<String, String> before = Map.copyOf(browser);

        complete(send("pay"), 402, Map.of());

        assertThat(browser).isEqualTo(before);
    }

    @Test
    void whenStageHasResponseCheck_thenItAloneDecides() {
        use(flow(1).stage("book")
                .stage("pay", "responseValidator", "response.body.state == 'paid'")
                .stage("confirm"));
        send("book");
        succeed();

        complete(send("pay"), 200, Map.of("body", Map.of("state", "declined")));
        assertThat(send("confirm").blockedWith()).isPresent();
        complete(send("pay"), 200, Map.of("body", "not an object"));
        assertThat(send("confirm").blockedWith()).isPresent();
        complete(send("pay"), 500, Map.of("body", Map.of("state", "paid")));
        assertThat(send("confirm").blockedWith()).isEmpty();
    }

    @Test
    void whenOldCookieIsSentAgain_thenClientStageCanRepeatButNotSkip() {
        use(flow(1).stage("book").stage("pay").stage("confirm"));
        send("book");
        succeed();
        Map<String, String> old = Map.copyOf(browser);
        send("pay");
        succeed();

        browser.putAll(old);

        assertThat(send("confirm").blockedWith()).contains(Verdict.VIOLATION);
        assertThat(send("pay").blockedWith()).isEmpty();
    }

    @Test
    void whenAudienceChanges_thenCookiesAreWorthless() {
        use(flow(1).stage("book").stage("pay"));
        send("book");
        succeed();

        configuration.publish("team-a", flow(1).stage("book").stage("pay").build());

        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
    }

    // The property goes away with a restart, and the runs of the time before are still in the browsers.
    @Test
    void whenServiceOnlyMonitoredFlow_thenRunThatBrokeRuleIsBlockedAfterwards() {
        SampleFlow flow = flow(1).stage("book")
                .stage("pay")
                .stage("confirm")
                .stage("rate")
                .build();
        configuration = new TestConfiguration(Set.of(1L));
        configuration.publish(flow);
        send("book");
        succeed();
        send("confirm");
        succeed();

        configuration = new TestConfiguration(flow);

        assertThat(send("rate").blockedWith()).contains(Verdict.VIOLATION);
    }

    @Test
    void whenVersionOfTheRunIsMissing_thenGuardianAsksForChanges() {
        use(flow(1).version(10, 10).stage("book").stage("pay"));
        send("book");
        succeed();

        configuration.publish(flow(1).version(11, 11).stage("book").stage("pay").build());

        assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        assertThat(configuration.askedForRefresh).hasValue(1);
    }

    // The same request would ask again and again, because the version is there and cannot be used.
    @Test
    void whenVersionOfTheRunCannotBeUsed_thenLogNamesItAndGuardianDoesNotAskForChanges() {
        use(flow(1).version(10, 10).stage("book").stage("pay"));
        send("book");
        succeed();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger(DecisionLog.class);
        logger.addAppender(logs);

        configuration = new TestConfiguration();
        configuration.publishWithProblems(
                flow(1).version(11, 11).stage("book").stage("pay").build(),
                flow(1).version(10, 11).stage("book").stage("pay").build().with("requires", "[\"NEW\"]"));

        assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        logger.detachAppender(logs);
        assertThat(configuration.askedForRefresh).hasValue(0);
        assertThat(logs.list)
                .singleElement()
                .extracting(ILoggingEvent::getFormattedMessage)
                .asString()
                .contains("one of its stages of version 10: this application cannot use the version of its run");
    }

    // After somebody restored an older database of guardian-server, no refresh brings the version back.
    @Test
    void whenVersionOfTheRunDoesNotExistAnyMore_thenUserCanStartAgain() {
        use(flow(1).version(10, 10).stage("book").stage("pay"));
        send("book");
        succeed();

        configuration.publish(flow(1).version(11, 11).stage("book").stage("pay").build());
        configuration.askedAt = Instant.now().plusSeconds(6);

        assertThat(send("pay").blockedWith()).contains(Verdict.RUN_NOT_FOUND);
        assertThat(send("book").blockedWith()).isEmpty();
        succeed();
        assertThat(send("pay").blockedWith()).isEmpty();
    }

    // Somebody can start a version anyway, so a run can come here before its version does.
    @Test
    void whenRunStartedAfterThisInstanceAskedForChanges_thenItsVersionIsOnlyMissingYet() {
        use(flow(1).version(11, 11).stage("book").stage("pay"));
        send("book");
        succeed();

        configuration = new TestConfiguration(
                flow(1).version(10, 10).stage("book").stage("pay").build());
        configuration.askedAt = Instant.now();

        assertThat(send("pay").blockedWith()).contains(Verdict.UNAVAILABLE);
        assertThat(configuration.askedForRefresh).hasValue(1);
        assertThat(send("book").blockedWith())
                .as("a new run needs only what is here")
                .isEmpty();
    }

    // guardian-server names it, so nothing is missing, and asking again would not help.
    @Test
    void whenVersionOfTheRunHasNoStageHereAnyMore_thenRequestPasses() {
        use(flow(1).version(11, 11).stage("book").stage("pay"));
        send("book");
        succeed();

        configuration = new TestConfiguration(
                flow(1).version(10, 11).stage("book").stage("pay").build());

        assertThat(check("pay", Map.of())).isEmpty();
        assertThat(configuration.askedForRefresh).hasValue(0);
    }

    @Test
    void whenAskingForChangesFails_thenRequestIsStillCheckedByOtherFlows() {
        use(flow(1).mode("MONITOR").version(10, 10).stage("book").stage("pay"));
        send("book");
        succeed();
        configuration.publish(
                flow(1).mode("MONITOR")
                        .version(11, 11)
                        .stage("book")
                        .stage("pay")
                        .build(),
                flow(2).stage("pay").stage("confirm").build());
        configuration.defect = new NoSuchMethodError("This is a defect");

        assertThat(send("pay").blockedWith()).isEmpty();
        assertThat(last.canMoveRuns()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENFORCE", "MONITOR", "CONTEXT_ONLY"})
    void whenCheckOfFlowEndsInError_thenItCountsAsDefectOfThisFlow(String mode) {
        use(flow(1).mode(mode)
                .stage("book", "requestValidator", "request.body.id == 1")
                .stage("pay"));
        for (Error error : List.of(new NoSuchMethodError(), new StackOverflowError())) {
            Optional<GuardedRequest> checked = check("book", failingMap(error));

            assertThat(checked.flatMap(GuardedRequest::blockedWith))
                    .isEqualTo("ENFORCE".equals(mode) ? Optional.of(Verdict.UNAVAILABLE) : Optional.empty());
        }
    }

    @Test
    void whenStoringValueEndsInDefect_thenOnlyEnforcedFlowPassesItOn() {
        Map<String, Object> broken = failingMap(new NoSuchMethodError("This is a defect"));
        use(flow(1).mode("MONITOR").stage("book").stage("pay"));
        send("book").context().put("id", broken);

        use(flow(1).stage("book").stage("pay"));
        RequestContext enforced = send("book").context();
        assertThatExceptionOfType(NoSuchMethodError.class).isThrownBy(() -> enforced.put("id", broken));
    }

    private static Map<String, Object> failingMap(Error error) {
        return new AbstractMap<>() {
            @Override
            public Set<Entry<String, Object>> entrySet() {
                throw error;
            }
        };
    }

    private void use(FlowBuilder... flows) {
        configuration = new TestConfiguration(
                Arrays.stream(flows).map(FlowBuilder::build).toArray(SampleFlow[]::new));
    }

    private GuardedRequest send(String stage) {
        return send(stage, Map.of());
    }

    private GuardedRequest send(String stage, Map<String, Object> body) {
        last = check(stage, body).orElseThrow();
        return last;
    }

    private Optional<GuardedRequest> check(String stage, Map<String, Object> body) {
        FlowGuard guard = new FlowGuard(
                configuration,
                new StorageSettings(keyRing, new CookieSettings(null, true, 4_096, 7_168), RedisStores.none(), 16_384),
                Clock.systemUTC(),
                new DecisionLog(log),
                log);
        return guard.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", body),
                new RequestCookies(Map.copyOf(browser), 0),
                Caller.notAsked()));
    }

    private void succeed() {
        assertThat(last.blockedWith()).isEmpty();
        complete(last, 200, Map.of());
    }

    private void complete(GuardedRequest request, int status, Map<String, Object> response) {
        for (CookieChange change : request.complete(status, response)) {
            if (change.value().isEmpty()) {
                browser.remove(change.name());
            } else {
                browser.put(change.name(), change.value());
            }
        }
    }
}
