package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** What a run is worth after its flow changed to {@code ENFORCE}. Decision 8 has the rules. */
class ModeChangeTest {

    private static final String[] STORAGES = {"CLIENT", "SERVER"};
    private static final String[] MODES = {"ENFORCE", "MONITOR", "CONTEXT_ONLY"};
    private static final int SEARCHED_FLOWS = 300;
    private static final int REQUESTS_PER_FLOW = 60;

    private final Logger log = (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian");
    private Map<String, String> browser = new HashMap<>();
    private int accepted;
    private int refused;
    private World world;
    private FlowGuard instance;

    @BeforeEach
    void silenceLog() {
        log.setLevel(Level.OFF);
    }

    @AfterEach
    void restoreLog() {
        log.setLevel(null);
    }

    /** Paying needs the right amount. The storage is the one after each stage. */
    private static FlowBuilder payment(String mode, String book, String pay, String check) {
        return flow(1).mode(mode)
                .stage("book", "storagePolicy", book)
                .stage("pay", "storagePolicy", pay, "requestValidator", "request.body.amount == 40")
                .stage("check", "storagePolicy", check)
                .stage("confirm");
    }

    @ParameterizedTest
    @CsvSource({
        "MONITOR, CLIENT, CLIENT, CLIENT",
        "MONITOR, CLIENT, SERVER, CLIENT",
        "MONITOR, CLIENT, CLIENT, SERVER",
        "MONITOR, SERVER, CLIENT, SERVER",
        "MONITOR, SERVER, SERVER, SERVER",
        "CONTEXT_ONLY, CLIENT, CLIENT, CLIENT",
        "CONTEXT_ONLY, CLIENT, SERVER, CLIENT",
        "CONTEXT_ONLY, CLIENT, CLIENT, SERVER",
        "CONTEXT_ONLY, SERVER, CLIENT, SERVER",
        "CONTEXT_ONLY, SERVER, SERVER, SERVER"
    })
    void whenTooLittleWasPaidBeforeEnforce_thenRunIsBlockedUntilTheUserStartsAgain(
            String mode, String book, String pay, String check) {
        use(payment(mode, book, pay, check));
        pass("book", 40);
        pass("pay", 1);
        Map<String, String> afterPayment = browser;

        world.publish(payment("ENFORCE", book, pay, check));
        requireBlockedAsBeforeEnforce("check");

        // The mark also survives another stage, and with it another storage.
        world.publish(payment("MONITOR", book, pay, check));
        browser = afterPayment;
        pass("check", 40);
        world.publish(payment("ENFORCE", book, pay, check));
        requireBlockedAsBeforeEnforce("confirm");

        pass("book", 40);
        pass("pay", 40);
        pass("check", 40);
        pass("confirm", 40);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENT", "SERVER"})
    void whenRunKeptTheRulesInMonitor_thenItGoesOnInEnforce(String storage) {
        use(payment("MONITOR", storage, storage, storage));
        pass("book", 40);
        pass("pay", 40);

        world.publish(payment("ENFORCE", storage, storage, storage));

        pass("check", 40);
        pass("confirm", 40);
        assertThat(world.refused).isEmpty();
    }

    @Test
    void whenNothingWasChecked_thenRunIsBlockedAlthoughItKeptTheRules() {
        use(payment("ENFORCE", "CLIENT", "CLIENT", "CLIENT"));
        pass("book", 40);
        world.publish(payment("CONTEXT_ONLY", "CLIENT", "CLIENT", "CLIENT"));
        pass("pay", 40);
        world.publish(payment("MONITOR", "CLIENT", "CLIENT", "CLIENT"));
        pass("check", 40);
        world.publish(payment("ENFORCE", "CLIENT", "CLIENT", "CLIENT"));

        requireBlockedAsBeforeEnforce("confirm");
    }

    @Test
    void whenRunOnlyWaitedInContextOnly_thenItGoesOn() {
        use(payment("ENFORCE", "CLIENT", "SERVER", "CLIENT"));
        pass("book", 40);
        world.publish(payment("CONTEXT_ONLY", "CLIENT", "SERVER", "CLIENT"));
        world.publish(payment("ENFORCE", "CLIENT", "SERVER", "CLIENT"));

        pass("pay", 40);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONITOR", "CONTEXT_ONLY"})
    void whenLookupFindsMarkedRun_thenItLooksLikeNoRun(String mode) {
        use(webhook(mode));
        GuardedRequest payment = send("pay", Map.of("amount", 1));
        payment.context().put("id", "p-1");
        browser = World.succeed(payment, browser);
        world.publish(webhook("ENFORCE"));
        Map<String, String> cookies = browser;
        browser = Map.of();

        assertThat(send("webhook", Map.of("id", "p-1")).blockedWith()).contains(Verdict.LOOKUP_REFUSED);
        assertThat(world.refused)
                .last()
                .satisfies(result -> assertThat(result.problem().rule()).isEqualTo(Rule.BEFORE_ENFORCE));

        // The webhook moves the run on without a check, and the browser cannot use it either.
        world.publish(webhook(mode));
        World.succeed(send("webhook", Map.of("id", "p-1")), browser);
        world.publish(webhook("ENFORCE"));
        browser = cookies;
        requireBlockedAsBeforeEnforce("confirm");
    }

    private static FlowBuilder webhook(String mode) {
        return flow(1).mode(mode)
                .stage(
                        "pay",
                        "storagePolicy",
                        "SERVER",
                        "indexParams",
                        "{'payment': [context.id]}",
                        "requestValidator",
                        "request.body.amount == 40")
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

    @Test
    void whenOneOfSeveralFlowsHasMarkedRun_thenTheOtherDoesNotExcuseIt() {
        FlowBuilder other = flow(2).stage("choose").stage("check");
        use(payment("MONITOR", "CLIENT", "CLIENT", "CLIENT"), other);
        pass("choose", 40);
        pass("book", 40);
        pass("pay", 1);

        world.publish(payment("ENFORCE", "CLIENT", "CLIENT", "CLIENT"), other);

        requireBlockedAsBeforeEnforce("check");
    }

    @Test
    void whenFirstStageRepeats_thenItStartsCleanRunInsteadOfGoingOnWithMarkedOne() {
        FlowBuilder repeating = flow(1).mode("CONTEXT_ONLY")
                .stage("book", "repeatMax", "null")
                .connect(1, 1)
                .stage("confirm");
        use(repeating);
        pass("book", 40);
        world.publish(repeating.mode("ENFORCE"));

        requireBlockedAsBeforeEnforce("confirm");
        GuardedRequest again = send("book", Map.of());
        assertThat(again.blockedWith()).isEmpty();
        browser = World.succeed(again, browser);

        pass("confirm", 40);
    }

    /** In {@code ENFORCE} the handler would have failed, so the run would not have an old price now. */
    @Test
    void whenValueWasLeftOutInMonitor_thenRunCannotGoOnWithTheOldOne() {
        FlowBuilder flow = flow(1).mode("MONITOR").stage("book").stage("change").stage("pay");
        use(flow);
        GuardedRequest booking = send("book", Map.of());
        booking.context().put("price", 1);
        browser = World.succeed(booking, browser);
        GuardedRequest change = send("change", Map.of());
        change.context().put("price", "x".repeat(10_000));
        browser = World.succeed(change, browser);

        world.publish(flow.mode("ENFORCE"));

        requireBlockedAsBeforeEnforce("pay");
    }

    /**
     * Tries many orders of requests, old cookies and changes of the mode. The handler writes into the context whether
     * its run kept all rules so far, which is what the mark has to say.
     */
    @Test
    void whenModeChangesManyTimes_thenEnforceOnlyAcceptsRunsThatKeptTheRules() {
        for (int seed = 0; seed < SEARCHED_FLOWS; seed++) {
            searchFlow(seed);
        }
        assertThat(accepted).isGreaterThan(SEARCHED_FLOWS);
        assertThat(refused).isGreaterThan(SEARCHED_FLOWS);
    }

    private void searchFlow(int seed) {
        Random random = new Random(seed);
        String[] storages = {pick(random, STORAGES), pick(random, STORAGES), pick(random, STORAGES)};
        String mode = pick(random, MODES);
        use(payment(mode, storages[0], storages[1], storages[2]));
        List<Map<String, String>> cookies = new ArrayList<>(List.of(Map.of()));
        for (int i = 0; i < REQUESTS_PER_FLOW; i++) {
            if (random.nextInt(4) == 0) {
                mode = pick(random, MODES);
                world.publish(payment(mode, storages[0], storages[1], storages[2]));
            }
            // Mostly the newest cookie, so that runs get far.
            browser = cookies.get(random.nextInt(3) == 0 ? random.nextInt(cookies.size()) : cookies.size() - 1);
            sendAny(random, mode).ifPresent(cookies::add);
        }
    }

    /** Returns the cookies afterwards. Empty when the request was blocked. */
    private Optional<Map<String, String>> sendAny(Random random, String mode) {
        world.refused.clear();
        String stage = pick(random, "book", "pay", "check", "confirm");
        GuardedRequest request = send(stage, Map.of("amount", random.nextInt(3) == 0 ? 1 : 40));
        if (request.blockedWith().isPresent()) {
            refused += world.refused.get(0).problem().rule() == Rule.BEFORE_ENFORCE ? 1 : 0;
            return Optional.empty();
        }
        boolean wasClean = request.context().get("clean", Boolean.class).orElse(true);
        if ("ENFORCE".equals(mode)) {
            assertThat(wasClean).isTrue();
            accepted++;
        }
        request.context().put("clean", wasClean && !"CONTEXT_ONLY".equals(mode) && world.refused.isEmpty());
        return Optional.of(World.succeed(request, browser));
    }

    private static String pick(Random random, String... values) {
        return values[random.nextInt(values.length)];
    }

    private void use(FlowBuilder... flows) {
        world = new World(flows);
        instance = world.newInstance();
        browser = new HashMap<>();
    }

    private void pass(String stage, int amount) {
        GuardedRequest request = send(stage, Map.of("amount", amount));
        assertThat(request.blockedWith()).as(stage).isEmpty();
        browser = World.succeed(request, browser);
    }

    private void requireBlockedAsBeforeEnforce(String stage) {
        world.refused.clear();
        assertThat(send(stage, Map.of("amount", 40)).blockedWith()).as(stage).contains(Verdict.VIOLATION);
        assertThat(world.refused).extracting(result -> result.problem().rule()).containsExactly(Rule.BEFORE_ENFORCE);
    }

    private GuardedRequest send(String stage, Map<String, ?> body) {
        return instance.check(new IncomingRequest(
                        Map.of("method", "POST", "path", "/" + stage, "body", body),
                        new RequestCookies(Map.copyOf(browser), 0),
                        Caller.notAsked()))
                .orElseThrow();
    }
}
