package io.github.prottayray.guardian.core.internal.request;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisState;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationStore;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class DecisionListenerTest {

    private static final int NORMAL_SIZE = 4_096;

    private final Logger logger = (Logger) LoggerFactory.getLogger(DecisionLog.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final Map<String, String> browser = new HashMap<>();
    private final List<String> heard = new ArrayList<>();
    private final LimitedLog log = new LimitedLog();
    private RedisStores stores = RedisStores.none();
    private FlowGuard guard;

    @BeforeEach
    void readLog() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void stopReadingLog() {
        logger.detachAppender(lines);
        log.close();
    }

    private final class Recorder implements DecisionListener {

        @Override
        public void allowed(FlowResult result) {
            heard.add("allowed " + result.stage().name());
        }

        @Override
        public void refused(FlowResult result) {
            // Without a stage when it is not certain which one the request is.
            String stage = result.stage() == null ? "" : result.stage().name() + " ";
            heard.add("refused " + stage + result.problem().rule());
        }

        @Override
        public void handled(Flow flow, StageExecution execution, Rule failed) {
            heard.add(
                    failed == null
                            ? "done " + execution.stage().name()
                            : "not done " + execution.stage().name() + " " + failed);
        }

        @Override
        public void unsaved(Flow flow, StageExecution execution) {
            heard.add("unsaved " + execution.stage().name());
        }
    }

    // With a list of calls, only saving is broken.
    private record BrokenStores(List<String> calls) implements RedisStores {

        @Override
        public RunStore forScope(KeyScope scope) {
            return fake(RunStore.class, method -> {
                if (calls == null) {
                    throw new IllegalStateException("This is a defect");
                }
                return fake(RunLock.class, this::callLock);
            });
        }

        private Object callLock(String method) {
            calls.add(method);
            return switch (method) {
                case "save" -> throw new IllegalStateException("This is a defect");
                case "now" -> Instant.now();
                case "runId" -> "id";
                default -> null;
            };
        }

        private static <T> T fake(Class<T> type, Function<String, Object> answers) {
            return type.cast(Proxy.newProxyInstance(
                    type.getClassLoader(),
                    new Class<?>[] {type},
                    (proxy, method, arguments) -> switch (method.getName()) {
                        case "equals" -> proxy == arguments[0];
                        case "hashCode" -> 1;
                        default -> answers.apply(method.getName());
                    }));
        }

        @Override
        public Optional<ConfigurationStore> configurationStore(ConfigurationFormat format) {
            return Optional.empty();
        }

        @Override
        public RedisState state() {
            return RedisState.AVAILABLE;
        }

        @Override
        public void close() {}
    }

    @Test
    void whenStageIsDone_thenItIsHeardTwice() {
        use(NORMAL_SIZE, flow(1).stage("book").stage("pay"));

        complete(send("book"), 200);

        assertThat(heard).containsExactly("allowed book", "done book");
    }

    @Test
    void whenApplicationFails_thenStageIsNotDone() {
        use(NORMAL_SIZE, flow(1).stage("book").stage("pay"));

        complete(send("book"), 500);
        send("book").abandon();

        assertThat(heard)
                .containsExactly(
                        "allowed book",
                        "not done book RESPONSE_STATUS",
                        "allowed book",
                        "not done book RESPONSE_STATUS");
    }

    @Test
    void whenConnectionBreaksAfterTheStageIsDone_thenItStaysDone() {
        use(NORMAL_SIZE, flow(1).stage("book").stage("pay"));
        GuardedRequest request = send("book");
        complete(request, 200);

        request.abandon();

        assertThat(heard).containsExactly("allowed book", "done book");
    }

    @Test
    void whenCookieDoesNotFit_thenRunIsUnsaved() {
        use(10, flow(1).stage("book").stage("pay"));

        complete(send("book"), 200);

        assertThat(heard).containsExactly("allowed book", "unsaved book");
    }

    @Test
    void whenRequestIsRefused_thenOnlyThatIsHeard() {
        use(NORMAL_SIZE, flow(1).stage("book").stage("pay"));

        send("pay");

        assertThat(heard).containsExactly("refused pay RUN");
    }

    @Test
    void whenListenerFails_thenRequestAndOtherListenersGoOn() {
        use(
                NORMAL_SIZE,
                new DecisionListener() {
                    @Override
                    public void allowed(FlowResult result) {
                        throw new IllegalStateException("The listener is broken");
                    }
                },
                flow(1).stage("book").stage("pay"));

        complete(send("book"), 200);

        assertThat(heard).containsExactly("allowed book", "done book");
    }

    @Test
    void whenGuardianHasDefect_thenMonitoredFlowReportsItAndLetsTheRequestPass() {
        stores = new BrokenStores(null);
        use(
                NORMAL_SIZE,
                flow(1).mode("MONITOR").stage("book", "storagePolicy", "SERVER").stage("pay"));

        assertThat(send("book").blockedWith()).isEmpty();

        assertThat(heard).containsExactly("refused UNAVAILABLE");
    }

    // The handler has done its work, so its response counts.
    @Test
    void whenSavingHasDefect_thenResponseStaysAndOtherRunMovesOnAndLockEnds() {
        List<String> calls = new ArrayList<>();
        stores = new BrokenStores(calls);
        use(
                NORMAL_SIZE,
                new DecisionListener() {},
                flow(1).stage("book", "storagePolicy", "SERVER").stage("pay"),
                flow(2).stage("book").stage("rate"));
        GuardedRequest request = send("book");

        complete(request, 200);

        assertThat(heard).containsExactly("allowed book", "allowed book", "unsaved book", "done book");
        assertThat(browser).hasSize(1);
        assertThat(calls).containsSubsequence("save", "release");
    }

    @Test
    void whenDefectHappensForEveryRequest_thenLogHasItsStackTraceOnlyOnce() {
        Logger guardLogger = (Logger) LoggerFactory.getLogger(FlowChecks.class);
        guardLogger.addAppender(lines);
        stores = new BrokenStores(null);
        use(NORMAL_SIZE, flow(1).stage("book", "storagePolicy", "SERVER").stage("pay"));

        for (int i = 0; i < 100; i++) {
            send("book");
        }
        guardLogger.detachAppender(lines);

        assertThat(lines.list)
                .filteredOn(line -> line.getFormattedMessage().startsWith("Checking a request"))
                .hasSize(LimitedLog.LINES_PER_MINUTE);
        assertThat(lines.list)
                .filteredOn(line -> line.getThrowableProxy() != null)
                .hasSize(1);
    }

    @Test
    void whenManyRequestsAreRefused_thenLogHasTheFirstOnesAndTheNumberOfOthers() {
        use(NORMAL_SIZE, flow(1).mode("MONITOR").stage("book").stage("pay").stage("confirm"));
        for (int i = 0; i < 100; i++) {
            send("pay");
        }
        send("confirm");

        assertThat(messages()).hasSize(LimitedLog.LINES_PER_MINUTE + 1);
        log.summarize();
        assertThat(messages())
                .hasSize(LimitedLog.LINES_PER_MINUTE + 2)
                .last()
                .asString()
                .startsWith("95 more times in the last minute: Flow \"Flow 1\" (ID 1) would block a request for stage"
                        + " \"pay\": ");

        log.summarize();
        send("pay");
        assertThat(messages()).hasSize(LimitedLog.LINES_PER_MINUTE + 3);
    }

    @Test
    void whenTimesDiffer_thenRefusalsStillCountAsTheSame() {
        use(NORMAL_SIZE, flow(1).mode("ENFORCE").stage("book").stage("pay", "delayMinMs", "60000"));
        complete(send("book"), 200);
        for (int i = 0; i < 20; i++) {
            send("pay");
        }

        log.close();

        assertThat(messages())
                .hasSize(LimitedLog.LINES_PER_MINUTE + 1)
                .last()
                .asString()
                .startsWith("15 more times")
                .endsWith("it came too early after the stage before");
    }

    private List<String> messages() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void use(int cookieSize, FlowBuilder flow) {
        use(cookieSize, new DecisionListener() {}, flow);
    }

    private void use(int cookieSize, DecisionListener first, FlowBuilder... flows) {
        guard = new FlowGuard(
                new TestConfiguration(
                        Arrays.stream(flows).map(FlowBuilder::build).toArray(SampleFlow[]::new)),
                new StorageSettings(
                        TestKeys.ring("k1"), new CookieSettings(null, true, cookieSize, 7_168), stores, 16_384),
                Clock.systemUTC(),
                DecisionListener.all(List.of(first, new Recorder(), new DecisionLog(log))),
                log);
    }

    private GuardedRequest send(String stage) {
        return guard.check(new IncomingRequest(
                        Map.of("method", "POST", "path", "/" + stage, "body", Map.of()),
                        new RequestCookies(Map.copyOf(browser), 0),
                        Caller.notAsked()))
                .orElseThrow();
    }

    private void complete(GuardedRequest request, int status) {
        for (CookieChange change : request.complete(status, Map.of())) {
            browser.put(change.name(), change.value());
        }
    }
}
